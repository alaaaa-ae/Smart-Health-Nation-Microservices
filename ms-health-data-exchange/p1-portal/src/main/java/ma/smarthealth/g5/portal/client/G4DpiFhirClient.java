package ma.smarthealth.g5.portal.client;

import java.util.List;
import java.util.Optional;
import ma.smarthealth.g5.portal.patient.EncounterDetail;
import ma.smarthealth.g5.portal.patient.EncounterSummary;
import ma.smarthealth.g5.portal.patient.PatientClinicalSummary;
import ma.smarthealth.g5.portal.patient.PatientIdentity;
import ma.smarthealth.g5.portal.security.UserContext;
import tools.jackson.databind.JsonNode;

/**
 * Port vers le DPI G4. Les routes et profils FHIR restent a confirmer par G4.
 */
public interface G4DpiFhirClient {
    List<PatientIdentity> findPatientsByIns(String ins, UserContext user);

    Optional<PatientIdentity> getPatientByIns(String ins, UserContext user);

    /** Returns a contact address only if the caller may read the patient's full FHIR record. */
    default Optional<String> getConsentEmail(PatientIdentity patient, UserContext user) {
        return Optional.empty();
    }

    List<EncounterSummary> getEncountersByIns(String ins, UserContext user);

    PatientClinicalSummary getClinicalSummaryByIns(String ins, UserContext user);

    Optional<EncounterDetail> getEncounter(
            String encounterId, String patientIns, String patientReference, UserContext user);

    /** Returns the unprojected FHIR R4 $everything Bundle for dossier assembly. */
    JsonNode getEverythingBundle(String patientReference, UserContext user);
}
