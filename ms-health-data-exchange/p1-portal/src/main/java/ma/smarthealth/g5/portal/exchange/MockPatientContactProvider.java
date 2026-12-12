package ma.smarthealth.g5.portal.exchange;

import java.util.Optional;
import ma.smarthealth.g5.portal.patient.PatientIdentity;
import ma.smarthealth.g5.portal.security.UserContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = {"app.auth.mode", "app.g4.mode"}, havingValue = "mock", matchIfMissing = true)
public class MockPatientContactProvider implements PatientContactProvider {
    private final String testRecipient;

    public MockPatientContactProvider(
            @Value("${app.exchange.mock-patient-email:}") String testRecipient) {
        this.testRecipient = testRecipient.trim();
    }

    @Override
    public Optional<String> emailForConsent(PatientIdentity patient, UserContext user) {
        return testRecipient.isBlank() ? Optional.empty() : Optional.of(testRecipient);
    }
}
