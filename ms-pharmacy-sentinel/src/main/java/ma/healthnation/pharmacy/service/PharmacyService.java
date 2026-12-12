package ma.healthnation.pharmacy.service;

import java.util.List;
import java.util.Locale;

import ma.healthnation.pharmacy.dto.PharmacyDto;
import ma.healthnation.pharmacy.entity.PharmacyEntity;
import ma.healthnation.pharmacy.entity.PharmacySector;
import ma.healthnation.pharmacy.repository.PharmacyRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PharmacyService {
    private final PharmacyRepository repository;

    public PharmacyService(PharmacyRepository repository) {
        this.repository = repository;
    }

    public List<PharmacyEntity> list(String query, String province, String region, Boolean active,
                                     PharmacySector sector) {
        return repository.findAll(query == null ? "" : query.strip(), normalizeFilter(province),
                normalizeFilter(region), active, sector);
    }

    public List<PharmacyEntity> list(String query, String province, String region, Boolean active) {
        return repository.findAll(query == null ? "" : query.strip(), normalizeFilter(province),
                normalizeFilter(region), active);
    }

    public PharmacyEntity find(String code) {
        return repository.findByCode(normalize(code)).orElseThrow(PharmacyService::notFound);
    }

    public PharmacyEntity update(String code, PharmacyDto request) {
        if (!normalize(code).equals(normalize(request.code()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Le code officine est immuable.");
        }
        PharmacyEntity current = find(code);
        if (request.sector() != null && request.sector() != current.sector()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Le secteur d'une pharmacie est immuable.");
        }
        return repository.update(toOffice(request, current.sector())).orElseThrow(PharmacyService::notFound);
    }

    public PharmacyEntity deactivate(String code) {
        return repository.setActive(normalize(code), false).orElseThrow(PharmacyService::notFound);
    }

    public PharmacyEntity reactivate(String code) {
        return repository.setActive(normalize(code), true).orElseThrow(PharmacyService::notFound);
    }

    public List<ma.healthnation.pharmacy.repository.PharmacyRepository.Territory> territories() {
        return repository.territories();
    }

    public PharmacyEntity create(PharmacyDto request) {
        PharmacyEntity office = toOffice(request, request.sector() == null ? PharmacySector.PRIVATE : request.sector());
        if (!repository.insert(office)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ce code officine existe déjà.");
        }
        return office;
    }

    public PharmacyEntity createPublic(PharmacyDto request) {
        PharmacyEntity office = toOffice(request, PharmacySector.PUBLIC);
        if (!repository.insert(office)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ce code pharmacie existe déjà.");
        }
        return office;
    }

    public PharmacyEntity requirePublic(String code) {
        PharmacyEntity office = find(code);
        if (office.sector() != PharmacySector.PUBLIC) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Les fiches privées ne sont pas accessibles dans la surveillance nominative.");
        }
        return office;
    }

    public PharmacySector sector(String code) {
        return repository.findSector(normalize(code)).orElseThrow(PharmacyService::notFound);
    }

    private PharmacyEntity toOffice(PharmacyDto request, PharmacySector sector) {
        String region = normalize(request.regionCode());
        String province = normalize(request.provinceCode());
        if (!repository.provinceBelongsToRegion(province, region)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "La province ne correspond pas à une région du référentiel territorial.");
        }
        return new PharmacyEntity(normalize(request.code()), request.name().strip(), request.address().strip(),
                region, province, request.communeCode(), request.phone(), true,
                request.latitude(), request.longitude(), sector);
    }

    private static String normalize(String value) {
        return value.strip().toUpperCase(Locale.ROOT);
    }

    private static String normalizeFilter(String value) {
        return value == null || value.isBlank() ? null : normalize(value);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Officine introuvable.");
    }
}
