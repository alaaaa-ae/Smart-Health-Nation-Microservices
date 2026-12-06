package ma.healthnation.pharmacy.service;

import java.util.List;
import java.util.UUID;

import ma.healthnation.pharmacy.dto.MedicationRequest;
import ma.healthnation.pharmacy.entity.MedicationEntity;
import ma.healthnation.pharmacy.repository.MedicationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class MedicationService {
    private final MedicationRepository repository;

    public MedicationService(MedicationRepository repository) {
        this.repository = repository;
    }

    public List<MedicationEntity> search(String code, String name, String productClass,
                                         Boolean ordonnanceRequise, Boolean active) {
        return repository.search(optional(code), name == null ? "" : name.strip(),
                optional(productClass), ordonnanceRequise, active);
    }

    public MedicationEntity find(UUID id) {
        return repository.find(id).orElseThrow(MedicationService::notFound);
    }

    public MedicationEntity findByReference(String system, String code) {
        return repository.findByReference(system.strip(), code.strip()).orElseThrow(MedicationService::notFound);
    }

    public MedicationEntity create(MedicationRequest request) {
        return repository.insert(fromRequest(UUID.randomUUID(), request, true))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "Ce couple système/code existe déjà dans le catalogue."));
    }

    public MedicationEntity update(UUID id, MedicationRequest request) {
        var current = find(id);
        if (!current.system().equals(request.system().strip()) || !current.code().equals(request.code().strip())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Le système et le code sont immuables.");
        }
        return repository.update(fromRequest(id, request, current.active())).orElseThrow(MedicationService::notFound);
    }

    public MedicationEntity deactivate(UUID id) {
        return repository.setActive(id, false).orElseThrow(MedicationService::notFound);
    }

    public MedicationEntity reactivate(UUID id) {
        return repository.setActive(id, true).orElseThrow(MedicationService::notFound);
    }

    private MedicationEntity fromRequest(UUID id, MedicationRequest request, boolean active) {
        return new MedicationEntity(id, request.system().strip(), request.code().strip(),
                request.internationalNonproprietaryName().strip(), request.brandName().strip(),
                request.strength().strip(), request.pharmaceuticalForm().strip(), optional(request.atcCode()),
                request.dispensingUnit().strip(), request.productClass().strip(), request.ordonnanceRequise(), active);
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Médicament introuvable.");
    }
}
