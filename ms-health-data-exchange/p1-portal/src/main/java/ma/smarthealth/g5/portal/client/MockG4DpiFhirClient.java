package ma.smarthealth.g5.portal.client;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import ma.smarthealth.g5.portal.patient.ClinicalItem;
import ma.smarthealth.g5.portal.patient.EncounterDetail;
import ma.smarthealth.g5.portal.patient.EncounterSummary;
import ma.smarthealth.g5.portal.patient.PatientClinicalSummary;
import ma.smarthealth.g5.portal.patient.PatientIdentity;
import ma.smarthealth.g5.portal.security.UserContext;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

@Component
@ConditionalOnProperty(name = "app.g4.mode", havingValue = "mock", matchIfMissing = true)
public class MockG4DpiFhirClient implements G4DpiFhirClient {
    private static final String RABAT = "HOSPITAL-RABAT";
    private static final String CASA = "HOSPITAL-CASA";
    private static final PatientIdentity PATIENT_1 = new PatientIdentity(
            "patient-fhir-demo-1001", "INS-DEMO-001", "Amine", "Exemple",
            "1985-04-12", "male", CASA);
    private static final PatientIdentity PATIENT_2 = new PatientIdentity(
            "patient-fhir-demo-1002", "INS-DEMO-002", "Nadia", "Fictive",
            "1978-09-23", "female", RABAT);
    private static final EncounterSummary ENCOUNTER_1 = new EncounterSummary(
            "encounter-fhir-demo-501", "in-progress", "Hospitalisation",
            "2026-12-03T08:30:00Z", null, RABAT, "Dr Amine Démo", "Suivi de démonstration");
    private static final EncounterSummary ENCOUNTER_2 = new EncounterSummary(
            "encounter-fhir-demo-499", "finished", "Consultation",
            "2026-10-10T10:00:00Z", "2026-10-10T10:35:00Z", RABAT,
            "Dr Amine Démo", "Consultation de démonstration");
    private static final EncounterSummary ENCOUNTER_3 = new EncounterSummary(
            "encounter-fhir-demo-498", "finished", "Consultation",
            "2026-09-18T09:00:00Z", "2026-09-18T09:25:00Z", RABAT,
            "Dr Amine Démo", "Consultation de démonstration");
    private static final List<ClinicalItem> OBSERVATIONS = List.of(
            new ClinicalItem("obs-demo-1", "Observation", "Tension arterielle", "2026-12-03T09:00:00Z",
                    "final", "120/80", "mmHg", "encounter-fhir-demo-501"),
            new ClinicalItem("obs-demo-2", "Observation", "Temperature", "2026-12-03T09:05:00Z",
                    "final", "36.8", "°C", "encounter-fhir-demo-501"));
    private static final List<ClinicalItem> CONDITIONS = List.of(
            new ClinicalItem("condition-demo-1", "Condition", "Antecedent fictif", "2024-01-01",
                    "active", null, null, null));
    private static final List<ClinicalItem> MEDICATIONS = List.of(
            new ClinicalItem("medication-request-demo-1", "MedicationRequest",
                    "Traitement de demonstration", "2026-12-03", "active", "1", "prise/jour", null));
    private static final List<ClinicalItem> PROCEDURES = List.of(
            new ClinicalItem("procedure-demo-1", "Procedure", "Acte de demonstration",
                    "2026-12-03T10:00:00Z", "completed", null, null, "encounter-fhir-demo-501"));
    private static final List<ClinicalItem> REPORTS = List.of(
            new ClinicalItem("report-demo-1", "DiagnosticReport", "Resultat de demonstration",
                    "2026-12-03T11:00:00Z", "final", null, null, null));
    private static final List<ClinicalItem> DOCUMENTS = List.of(
            new ClinicalItem("document-reference-demo-1", "DocumentReference",
                    "Compte rendu fictif (metadonnees uniquement)", "2026-12-03T11:30:00Z",
                    "current", null, null, "document-reference-demo-1"));

    private final Map<String, PatientIdentity> patients = Map.of(
            PATIENT_1.patientReference(), PATIENT_1,
            PATIENT_2.patientReference(), PATIENT_2);

    @Override
    public List<PatientIdentity> findPatientsByIns(String ins, UserContext user) {
        return patients.values().stream()
                .filter(patient -> patient.patientIns().equalsIgnoreCase(ins))
                .filter(patient -> canAccess(patient, user))
                .toList();
    }

    @Override
    public Optional<PatientIdentity> getPatientByIns(String ins, UserContext user) {
        PatientIdentity patient = patients.values().stream()
                .filter(value -> value.patientIns().equalsIgnoreCase(ins))
                .findFirst()
                .orElse(null);
        if (patient == null) {
            return Optional.empty();
        }
        verifyAccess(patient, user);
        return Optional.of(patient);
    }

    private Optional<PatientIdentity> getPatient(String patientReference, UserContext user) {
        PatientIdentity patient = patients.get(patientReference);
        if (patient == null) {
            return Optional.empty();
        }
        verifyAccess(patient, user);
        return Optional.of(patient);
    }

    @Override
    public List<EncounterSummary> getEncountersByIns(String ins, UserContext user) {
        PatientIdentity patient = getPatientByIns(ins, user).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found"));
        return PATIENT_1.patientReference().equals(patient.patientReference())
                ? List.of(ENCOUNTER_1, ENCOUNTER_2)
                : List.of(ENCOUNTER_3);
    }

    @Override
    public PatientClinicalSummary getClinicalSummaryByIns(String ins, UserContext user) {
        PatientIdentity patient = getPatientByIns(ins, user).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found"));
        boolean isFirstPatient = PATIENT_1.patientReference().equals(patient.patientReference());
        return new PatientClinicalSummary(
                List.of("Aucune allergie declaree dans ce jeu fictif"),
                List.of("Antecedent fictif"),
                isFirstPatient ? ENCOUNTER_2 : ENCOUNTER_3,
                isFirstPatient ? ENCOUNTER_1 : null,
                OBSERVATIONS, PROCEDURES, MEDICATIONS, REPORTS, DOCUMENTS);
    }

    @Override
    public Optional<EncounterDetail> getEncounter(
            String encounterId, String patientIns, String patientReference, UserContext user) {
        getPatient(patientReference, user).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found"));
        EncounterSummary encounter = getEncountersByIns(patientIns, user).stream()
                .filter(item -> item.encounterId().equals(encounterId))
                .findFirst()
                .orElse(null);
        if (encounter == null) {
            return Optional.empty();
        }
        return Optional.of(new EncounterDetail(encounter, OBSERVATIONS, CONDITIONS,
                PROCEDURES, MEDICATIONS, REPORTS, DOCUMENTS));
    }

    @Override
    public JsonNode getEverythingBundle(String patientReference, UserContext user) {
        PatientIdentity patient = getPatient(patientReference, user).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Patient not found"));
        var bundle = JsonNodeFactory.instance.objectNode();
        bundle.put("resourceType", "Bundle");
        bundle.put("type", "searchset");
        var entries = bundle.putArray("entry");
        var patientResource = JsonNodeFactory.instance.objectNode();
        patientResource.put("resourceType", "Patient");
        patientResource.put("id", patient.patientReference());
        var identifiers = patientResource.putArray("identifier");
        identifiers.addObject().put("value", patient.patientIns());
        entries.addObject().put("fullUrl", "Patient/" + patient.patientReference()).set("resource", patientResource);
        for (EncounterSummary encounter : getEncountersByIns(patient.patientIns(), user)) {
            var resource = JsonNodeFactory.instance.objectNode();
            resource.put("resourceType", "Encounter");
            resource.put("id", encounter.encounterId());
            resource.put("status", encounter.status());
            resource.putObject("subject").put("reference", "Patient/" + patient.patientReference());
            resource.putObject("serviceProvider").put("reference", "Organization/" + encounter.hospitalId());
            entries.addObject().put("fullUrl", "Encounter/" + encounter.encounterId()).set("resource", resource);
        }
        return bundle;
    }

    private boolean canAccess(PatientIdentity patient, UserContext user) {
        if (PATIENT_1.patientReference().equals(patient.patientReference())) {
            // Explicit fictitious DPI grant: the demo physician at Rabat may view this Casa patient.
            return "INPE-DEMO-001".equals(user.professionalId())
                    && RABAT.equals(user.activeHospitalId());
        }
        return RABAT.equals(user.activeHospitalId())
                && RABAT.equals(patient.currentHospitalId());
    }

    private void verifyAccess(PatientIdentity patient, UserContext user) {
        if (!canAccess(patient, user)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "The mock G4 adapter has no access grant for this patient at the selected hospital");
        }
    }
}
