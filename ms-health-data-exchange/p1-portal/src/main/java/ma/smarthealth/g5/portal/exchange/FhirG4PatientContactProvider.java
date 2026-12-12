package ma.smarthealth.g5.portal.exchange;

import java.util.Optional;
import ma.smarthealth.g5.portal.client.G4DpiFhirClient;
import ma.smarthealth.g5.portal.patient.PatientIdentity;
import ma.smarthealth.g5.portal.security.UserContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Reads the patient's FHIR telecom through G4 under the requesting doctor's own G1 token. */
@Component
@ConditionalOnProperty(name = "app.g4.mode", havingValue = "fhir")
public class FhirG4PatientContactProvider implements PatientContactProvider {
    private final G4DpiFhirClient g4Client;

    public FhirG4PatientContactProvider(G4DpiFhirClient g4Client) {
        this.g4Client = g4Client;
    }

    @Override
    public Optional<String> emailForConsent(PatientIdentity patient, UserContext user) {
        return g4Client.getConsentEmail(patient, user);
    }
}
