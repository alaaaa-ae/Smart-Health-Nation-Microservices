package ma.smarthealth.g5.portal.scribe;

import java.net.URI;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/** A small, explicit allowlist for the reviewed G4 synthetic fixture used by the local demo. */
@Component
public class SyntheticContextPolicy {
    private static final Set<String> LOCAL_G4_HOSTS = Set.of("localhost", "127.0.0.1", "host.docker.internal");
    private static final String DEMO_INS = "INS-0000000001";
    /** Any G4 stay of the fictitious demo patient: the patient, doctor and hospital checks below stay exact. */
    private static final Pattern DEMO_ENCOUNTER = Pattern.compile("cons-[0-9]{1,9}");
    private static final String DEMO_PATIENT_NAME = "Salma Alaoui";
    private static final String DEMO_DOCTOR = "INPE000000002";
    private static final String DEMO_HOSPITAL = "CHU-RAB-01";

    private final Environment environment;
    private final String mode;
    private final String source;

    public SyntheticContextPolicy(Environment environment, @Value("${app.g4.mode}") String mode,
            @Value("${app.g4.base-url}") String source) {
        this.environment = environment;
        this.mode = mode;
        this.source = source;
    }

    public boolean permits(ScribeContextController.Consultation c) {
        if (!environment.acceptsProfiles(Profiles.of("local", "test"))
                || environment.acceptsProfiles(Profiles.of("prod", "production"))
                ) return false;
        if ("mock".equalsIgnoreCase(mode)) return true;
        if (!"fhir".equalsIgnoreCase(mode)) return false;
        try {
            URI uri = URI.create(source);
            if (!LOCAL_G4_HOSTS.contains(uri.getHost()) || uri.getPort() != 8012
                    || !"/fhir/v1/mdp".equals(uri.getPath()) || !"http".equalsIgnoreCase(uri.getScheme())
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) return false;
        } catch (IllegalArgumentException e) {
            return false;
        }
        return DEMO_INS.equals(c.patientIns()) && c.encounterId() != null && DEMO_ENCOUNTER.matcher(c.encounterId()).matches()
                && DEMO_PATIENT_NAME.equals(c.patientName()) && DEMO_DOCTOR.equals(c.doctorInpe())
                && DEMO_HOSPITAL.equals(c.establishment());
    }
}
