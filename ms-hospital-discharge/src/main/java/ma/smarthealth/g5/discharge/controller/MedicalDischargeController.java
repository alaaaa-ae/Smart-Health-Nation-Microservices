package ma.smarthealth.g5.discharge.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Content;
import jakarta.validation.Valid;
import ma.smarthealth.g5.discharge.dto.request.CreateDischargeRequest;
import ma.smarthealth.g5.discharge.dto.response.DischargeDetailsResponse;
import ma.smarthealth.g5.discharge.dto.response.DischargeContextResponse;
import ma.smarthealth.g5.discharge.dto.response.DischargeResponse;
import ma.smarthealth.g5.discharge.dto.response.PreparedDischargeBundleResponse;
import ma.smarthealth.g5.discharge.service.DischargeFinalBundleService;
import ma.smarthealth.g5.discharge.service.MedicalDischargeService;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/discharge")
public class MedicalDischargeController {
    private final MedicalDischargeService service;
    private final DischargeFinalBundleService bundles;
    public MedicalDischargeController(MedicalDischargeService service, DischargeFinalBundleService bundles) {
        this.service = service;
        this.bundles = bundles;
    }

    @Operation(summary = "Initialiser une sortie hospitalière", description = "JWT G1 médecin requis ; règle provisoire : établissement actif et médecin du séjour identiques, classe IMP et statut in-progress. G4 est simulé tant que son contrat réel n'est pas intégré.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(content = @Content(examples = @ExampleObject(value = "{\"encounterId\":\"ENC-001\"}"))),
            responses = {@ApiResponse(responseCode="201", description="Workflow créé"), @ApiResponse(responseCode="400", description="Requête invalide"),
                    @ApiResponse(responseCode="401", description="Non authentifié"), @ApiResponse(responseCode="403", description="Accès refusé"),
                    @ApiResponse(responseCode="404", description="Séjour introuvable"), @ApiResponse(responseCode="409", description="Workflow déjà existant"),
                    @ApiResponse(responseCode="422", description="Séjour non éligible"), @ApiResponse(responseCode="502", description="Réponse G4 invalide"),
                    @ApiResponse(responseCode="503", description="G4 indisponible")})
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DischargeDetailsResponse create(@Valid @RequestBody CreateDischargeRequest request) {
        return service.createDischarge(request);
    }

    @GetMapping("/{id}")
    public DischargeDetailsResponse get(@PathVariable long id) { return service.getDischarge(id); }

    @GetMapping("/{id}/context")
    public DischargeContextResponse context(@PathVariable long id) { return service.getDischargeContext(id); }

    @PostMapping("/{id}/final-bundle")
    public PreparedDischargeBundleResponse prepareFinalBundle(@PathVariable long id) { return bundles.prepare(id); }

    @GetMapping("/{id}/final-bundle")
    public PreparedDischargeBundleResponse getFinalBundle(@PathVariable long id) { return bundles.getPrepared(id); }

    @GetMapping("/my")
    public Page<DischargeResponse> mine(@RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > 100)
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination");
        return service.getMyDischarges(page, size);
    }
}
