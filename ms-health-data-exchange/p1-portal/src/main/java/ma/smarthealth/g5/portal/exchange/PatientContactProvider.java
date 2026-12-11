package ma.smarthealth.g5.portal.exchange;

import java.util.Optional;
import ma.smarthealth.g5.portal.patient.PatientIdentity;
import ma.smarthealth.g5.portal.security.UserContext;

/** Resolves a patient consent recipient from the configured, authorized contact source. */
public interface PatientContactProvider {
    Optional<String> emailForConsent(PatientIdentity patient, UserContext user);
}
