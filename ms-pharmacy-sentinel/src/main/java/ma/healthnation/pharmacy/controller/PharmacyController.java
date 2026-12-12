package ma.healthnation.pharmacy.controller;

import java.util.List;

import ma.healthnation.pharmacy.dto.PharmacyDto;
import ma.healthnation.pharmacy.dto.PublicPharmacyCreateRequest;
import ma.healthnation.pharmacy.entity.PharmacyEntity;
import ma.healthnation.pharmacy.entity.PharmacySector;
import ma.healthnation.pharmacy.service.PharmacyService;
import ma.healthnation.pharmacy.service.OfficeImportService;
import ma.healthnation.pharmacy.service.PublicPharmacyRegistrationService;
import ma.healthnation.pharmacy.service.RegistryHistory;
import ma.healthnation.pharmacy.repository.PharmacyRepository.Territory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/sentinel/pharmacies")
public class PharmacyController {
    private final PharmacyService service;
    private final RegistryHistory history;
    private final OfficeImportService imports;
    private final PublicPharmacyRegistrationService publicRegistration;

    public PharmacyController(PharmacyService service, RegistryHistory history, OfficeImportService imports,
                              PublicPharmacyRegistrationService publicRegistration) {
        this.history = history;
        this.service = service;
        this.imports = imports;
        this.publicRegistration = publicRegistration;
    }

    @GetMapping
    public List<PharmacyEntity> list(@AuthenticationPrincipal Jwt jwt,
                                     @RequestParam(required = false) String q,
                                     @RequestParam(required = false) String provinceCode,
                                     @RequestParam(required = false) String regionCode,
                                     @RequestParam(required = false) Boolean active,
                                     @RequestParam(defaultValue = "PUBLIC") PharmacySector sector) {
        requireAdmin(jwt);
        if (sector != PharmacySector.PUBLIC) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "La surveillance nominative est limitée aux pharmacies publiques.");
        }
        return service.list(q, provinceCode, regionCode, active, sector);
    }

    @GetMapping("/{code}")
    public PharmacyEntity find(@AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        requireAdmin(jwt);
        return service.requirePublic(code);
    }

    @PutMapping("/{code}")
    public PharmacyEntity update(@AuthenticationPrincipal Jwt jwt, @PathVariable String code,
                                 @Validated(PharmacyDto.ManualEntry.class) @RequestBody PharmacyDto request) {
        requireAdmin(jwt);
        service.requirePublic(code);
        return history.writeAs(jwt, () -> service.update(code, request));
    }

    @PutMapping("/{code}/deactivation")
    public PharmacyEntity deactivate(@AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        requireAdmin(jwt);
        service.requirePublic(code);
        return history.writeAs(jwt, () -> service.deactivate(code));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PharmacyEntity create(@AuthenticationPrincipal Jwt jwt, @Validated(PharmacyDto.ManualEntry.class) @RequestBody PharmacyDto request) {
        requireAdmin(jwt);
        throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Utilisez /api/v1/sentinel/pharmacies/public avec le pharmacien associé.");
    }

    @PostMapping("/public")
    @ResponseStatus(HttpStatus.CREATED)
    public PharmacyEntity createPublic(@AuthenticationPrincipal Jwt jwt,
                                       @Validated(PharmacyDto.ManualEntry.class)
                                       @RequestBody PublicPharmacyCreateRequest request) {
        requireAdmin(jwt);
        return history.writeAs(jwt, () -> publicRegistration.create(request));
    }

    @PostMapping("/imports/preview")
    public List<OfficeImportService.Line> previewImport(@AuthenticationPrincipal Jwt jwt,
            @RequestBody List<OfficeImportService.Row> rows) {
        requireAdmin(jwt);
        return imports.preview(rows);
    }

    @PostMapping("/imports")
    public OfficeImportService.Result importOffices(@AuthenticationPrincipal Jwt jwt,
            @RequestBody List<OfficeImportService.Row> rows) {
        requireAdmin(jwt);
        return imports.save(jwt, rows);
    }

    @GetMapping("/{code}/authorization")
    public java.util.Optional<OfficeImportService.Authorization> authorization(
            @AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        requireAdmin(jwt);
        return imports.authorization(service.requirePublic(code).code());
    }

    @GetMapping("/territories")
    public List<Territory> territories(@AuthenticationPrincipal Jwt jwt) {
        requireAdmin(jwt);
        return service.territories();
    }

    @GetMapping("/{code}/history")
    public List<RegistryHistory.Entry> history(@AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        requireAdmin(jwt);
        return history.list("office", service.requirePublic(code).code());
    }

    @PutMapping("/{code}/reactivation")
    public PharmacyEntity reactivate(@AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
        requireAdmin(jwt);
        service.requirePublic(code);
        return history.writeAs(jwt, () -> service.reactivate(code));
    }

    static void requireAdmin(Jwt jwt) {
        List<String> roles = jwt == null ? null : jwt.getClaimAsStringList("roles");
        if (roles == null || !roles.contains("ADMIN_PHARMACIE")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Compte administrateur pharmacie requis.");
        }
    }
}
