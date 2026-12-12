package ma.smarthealth.g5.portal.exchange;

import java.util.Optional;
import ma.smarthealth.g5.portal.patient.PatientIdentity;
import ma.smarthealth.g5.portal.security.UserContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnExpression("'${app.auth.mode:oidc}'.equalsIgnoreCase('oidc') && '${app.g4.mode:mock}'.equalsIgnoreCase('mock')")
public class UnconfiguredPatientContactProvider implements PatientContactProvider {
    @Override
    public Optional<String> emailForConsent(PatientIdentity patient, UserContext user) {
        return Optional.empty();
    }
}
