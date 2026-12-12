package ma.healthnation.pharmacy.service;

import ma.healthnation.pharmacy.dto.PublicPharmacyCreateRequest;
import ma.healthnation.pharmacy.entity.PharmacyEntity;
import ma.healthnation.pharmacy.integration.G1PharmacistDirectory;
import ma.healthnation.pharmacy.repository.PharmacyAssignmentRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Creates a public pharmacy and its initial pharmacist assignment as one local transaction. */
@Service
public class PublicPharmacyRegistrationService {
    private final PharmacyService pharmacies;
    private final PharmacyAssignmentRepository assignments;
    private final G1PharmacistDirectory directory;

    public PublicPharmacyRegistrationService(PharmacyService pharmacies,
                                             PharmacyAssignmentRepository assignments,
                                             G1PharmacistDirectory directory) {
        this.pharmacies = pharmacies;
        this.assignments = assignments;
        this.directory = directory;
    }

    @Transactional
    public PharmacyEntity create(PublicPharmacyCreateRequest request) {
        var pharmacist = directory.findOrCreateForRegistration(request.pharmacist());
        PharmacyEntity office = pharmacies.createPublic(request.pharmacy());
        if (assignments.create(office.code(), pharmacist.uid(), pharmacist.inpe()).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Le pharmacien a déjà une affectation active ou la pharmacie n'est plus active.");
        }
        return office;
    }
}
