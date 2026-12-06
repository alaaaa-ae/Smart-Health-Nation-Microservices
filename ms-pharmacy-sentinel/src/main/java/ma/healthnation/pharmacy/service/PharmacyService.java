package ma.healthnation.pharmacy.service;

import java.util.List;
import java.util.Locale;

import ma.healthnation.pharmacy.dto.PharmacyDto;
import ma.healthnation.pharmacy.entity.PharmacyEntity;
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
        return repository.update(toOffice(request)).orElseThrow(PharmacyService::notFound);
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
        PharmacyEntity office = toOffice(request);
        if (!repository.insert(office)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ce code officine existe déjà.");
        }
        return office;
    }

    private PharmacyEntity toOffice(PharmacyDto request) {
        String region = normalize(request.regionCode());
        String province = normalize(request.provinceCode());
        if (!repository.provinceBelongsToRegion(province, region)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "La province ne correspond pas à une région du référentiel territorial.");
        }
        return new PharmacyEntity(normalize(request.code()), request.name().strip(), request.address().strip(),
                region, province, request.communeCode(), request.phone(), true,
                request.latitude(), request.longitude());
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
