package ma.healthnation.pharmacy.service;

import java.util.List;
import java.util.UUID;

import ma.healthnation.pharmacy.integration.G1PharmacistDirectory;
import ma.healthnation.pharmacy.repository.PharmacyAssignmentRepository;
import ma.healthnation.pharmacy.repository.PharmacyAssignmentRepository.Assignment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class PharmacyAssignmentService {
    private final PharmacyAssignmentRepository repository;
    private final PharmacyService pharmacies;
    private final G1PharmacistDirectory directory;

    public PharmacyAssignmentService(PharmacyAssignmentRepository repository, PharmacyService pharmacies,
                                     G1PharmacistDirectory directory) {
        this.repository = repository;
        this.pharmacies = pharmacies;
        this.directory = directory;
    }

    public List<Assignment> list(String code) {
        return repository.list(pharmacies.requirePublic(code).code());
    }

    public Assignment create(String code, long uid) {
        var office = pharmacies.requirePublic(code);
        if (!office.active()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Officine désactivée.");
        }
        var pharmacist = directory.findActive(uid);
        return repository.create(office.code(), pharmacist.uid(), pharmacist.inpe())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "Ce pharmacien a déjà une affectation active ou l’officine a été désactivée. "
                                + "Terminez l’affectation active avant de changer d’officine."));
    }

    public Assignment end(String code, UUID id) {
        return repository.end(pharmacies.requirePublic(code).code(), id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Affectation introuvable."));
    }

    public G1PharmacistDirectory.PharmacistPage pharmacists(int page) {
        return directory.list(page);
    }
}
