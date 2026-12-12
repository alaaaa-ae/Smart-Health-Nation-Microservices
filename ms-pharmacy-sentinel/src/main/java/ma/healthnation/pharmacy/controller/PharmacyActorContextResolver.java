package ma.healthnation.pharmacy.controller;

import java.util.List;

import ma.healthnation.pharmacy.config.DispensationSettings;
import ma.healthnation.pharmacy.repository.PharmacyAssignmentRepository;
import ma.healthnation.pharmacy.repository.PharmacyAssignmentRepository.Office;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Resolves active office assignments for a pharmacist authenticated by G1. */
@Component
public class PharmacyActorContextResolver {
    public static final String OFFICE_HEADER = "X-Pharmacy-Code";
    private final DispensationSettings settings;
    private final PharmacyAssignmentRepository assignments;
    private final boolean demoMapping;

    public PharmacyActorContextResolver(DispensationSettings settings, PharmacyAssignmentRepository assignments,
            @Value("${pharmacy.assignment.demo-mapping-enabled:false}") boolean demoMapping) {
        this.assignments = assignments;
        this.demoMapping = demoMapping;
        this.settings = settings;
    }

    public List<Office> accessibleOffices(Jwt jwt) {
        return offices(requirePharmacist(jwt));
    }

    public Actor resolve(Jwt jwt) {
        return resolve(jwt, null);
    }

    public Actor resolve(Jwt jwt, String selected) {
        var pharmacist = requirePharmacist(jwt);
        var offices = offices(pharmacist);
        if (selected != null && !selected.isBlank()) {
            return offices.stream().filter(office -> office.code().equalsIgnoreCase(selected.strip()))
                    .findFirst().map(office -> new Actor(pharmacist.uid(), office.code(), pharmacist.inpe(), office.sector()))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Accès à cette officine refusé."));
        }
        if (offices.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Aucune affectation active.");
        }
        if (offices.size() > 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Sélectionnez une officine avec X-Pharmacy-Code.");
        }
        return new Actor(pharmacist.uid(), offices.getFirst().code(), pharmacist.inpe(), offices.getFirst().sector());
    }

    private List<Office> offices(Pharmacist pharmacist) {
        var offices = assignments.accessibleOffices(pharmacist.uid(), pharmacist.inpe());
        if (demoMapping && offices.isEmpty() && !assignments.hasAssignmentHistory(pharmacist.uid())) {
            return settings.office(pharmacist.uid()).map(code -> List.of(new Office(code, code))).orElseGet(List::of);
        }
        return offices;
    }

    private Pharmacist requirePharmacist(Jwt jwt) {
        List<String> roles = jwt == null ? null : jwt.getClaimAsStringList("roles");
        String uid = jwt == null ? null : jwt.getClaimAsString("uid");
        String inpe = jwt == null ? null : jwt.getClaimAsString("inpe");
        if (roles == null || !roles.contains("PHARMACIEN") || uid == null || uid.isBlank()
                || inpe == null || inpe.isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Compte pharmacien requis");
        }
        return new Pharmacist(uid, inpe);
    }

    private record Pharmacist(String uid, String inpe) {}

    public record Actor(String uid, String officeCode, String inpe, ma.healthnation.pharmacy.entity.PharmacySector sector) {
        public Actor(String uid, String officeCode, String inpe) {
            this(uid, officeCode, inpe, ma.healthnation.pharmacy.entity.PharmacySector.PRIVATE);
        }
    }
}
