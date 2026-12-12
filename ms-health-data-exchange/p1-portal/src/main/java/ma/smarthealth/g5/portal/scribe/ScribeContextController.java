package ma.smarthealth.g5.portal.scribe;

import java.util.List;
import ma.smarthealth.g5.portal.patient.PatientRecordService;
import ma.smarthealth.g5.portal.security.UserContextResolver;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Supplies the already-authorized HDE context; Scribe does not read exchange_db. */
@RestController
@RequestMapping("/api/v1/patients")
public class ScribeContextController {
    private final PatientRecordService patients;
    private final UserContextResolver users;
    private final SyntheticContextPolicy synthetic;

    public ScribeContextController(PatientRecordService patients, UserContextResolver users,
            SyntheticContextPolicy synthetic) {
        this.patients = patients;
        this.users = users;
        this.synthetic = synthetic;
    }

    @GetMapping("/{ins}/scribe-context")
    public List<Consultation> consultations(@PathVariable String ins, @AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "X-Active-Hospital-Id", required = false) String hospital) {
        if (!ins.matches("[A-Za-z0-9-]{3,64}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid patient INS");
        var user = users.resolve(jwt, hospital, true);
        var patient = patients.getPatient(ins, user); // Existing doctor and G4 authorization checks.
        if (user.professionalId() == null || user.professionalId().isBlank())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Verified professional identifier required");
        var summary = patients.getClinicalSummary(ins, user);
        return patients.getEncounters(ins, user).stream()
                .filter(encounter -> user.activeHospitalId().equals(encounter.hospitalId()))
                .map(encounter -> new Consultation(patient.patientIns(), encounter.encounterId(),
                        patient.givenName() + " " + patient.familyName(), encounter.start(), user.professionalId(),
                        encounter.hospitalId(), encounter.reason(), String.join("; ", summary.allergies()),
                        false, encounter.type()))
                .map(c -> new Consultation(c.patientIns(), c.encounterId(), c.patientName(), c.consultationDate(),
                        c.doctorInpe(), c.establishment(), c.motif(), c.allergies(), synthetic.permits(c), c.medicalService()))
                .toList();
    }

    public record Consultation(String patientIns, String encounterId, String patientName, String consultationDate,
            String doctorInpe, String establishment, String motif, String allergies, boolean fictitious,
            String medicalService) {}
}
