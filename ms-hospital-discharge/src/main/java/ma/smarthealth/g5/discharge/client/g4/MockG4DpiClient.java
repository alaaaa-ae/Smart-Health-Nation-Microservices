package ma.smarthealth.g5.discharge.client.g4;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.smarthealth.g5.discharge.client.g4.dto.*;
import ma.smarthealth.g5.discharge.dto.request.*;
import ma.smarthealth.g5.discharge.exception.DpiServiceUnavailableException;
import ma.smarthealth.g5.discharge.client.G4DpiClient;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/** In-memory test adapter. Only generated metadata is retained; request contents are discarded. */
public class MockG4DpiClient implements G4DpiClient {
    public enum DocumentKind { REPORT, PRESCRIPTION, INSTRUCTIONS }

    private static final Instant ADMISSION = Instant.parse("2026-12-01T08:00:00Z");
    private static final Instant DOCUMENT_TIME = Instant.parse("2026-12-05T12:00:00Z");
    private static final G4PatientDto PATIENT = new G4PatientDto("TEST-INS-001", "PAT-001",
            "Patient", "Test", LocalDate.parse("1990-05-15"), "female");
    private static final Map<String, G4EncounterDto> ENCOUNTERS = Map.of(
            "ENC-001", encounter("ENC-001", "HOSP-001", "TEST-INPE-001", "IMP", "in-progress", null),
            "ENC-002", encounter("ENC-002", "HOSP-001", "TEST-INPE-001", "IMP", "finished", Instant.parse("2026-12-02T08:00:00Z")),
            "ENC-003", encounter("ENC-003", "HOSP-001", "TEST-INPE-001", "AMB", "in-progress", null),
            "ENC-004", encounter("ENC-004", "HOSP-002", "TEST-INPE-001", "IMP", "in-progress", null),
            "ENC-005", encounter("ENC-005", "HOSP-001", "TEST-INPE-002", "IMP", "in-progress", null));

    private final List<G4DocumentReferenceDto> documents = new ArrayList<>();
    private final Map<String, G4EncounterDto> additionalEncounters = new HashMap<>();
    private final EnumSet<DocumentKind> failedWrites = EnumSet.noneOf(DocumentKind.class);
    private boolean unavailable;
    private int sequence;
    private final ObjectMapper mapper = new ObjectMapper();

    private static G4EncounterDto encounter(String id, String hospital, String doctor, String kind, String status, Instant end) {
        return new G4EncounterDto(id, PATIENT.patientIns(), hospital, doctor, "Cardiologie", kind, status, ADMISSION, end);
    }

    @Override public synchronized G4PatientDto getPatientByIns(String patientIns) {
        checkAvailable();
        if (!PATIENT.patientIns().equals(patientIns)) throw new G4ResourceNotFoundException(G4ResourceNotFoundException.Resource.PATIENT);
        return PATIENT;
    }

    @Override public synchronized JsonNode getEverythingBundle(String patientIns, String encounterId) {
        checkAvailable();
        if (!PATIENT.patientIns().equals(patientIns)) throw new G4ResourceNotFoundException(G4ResourceNotFoundException.Resource.PATIENT);
        G4EncounterDto encounter = getEncounterById(encounterId);
        if (!patientIns.equals(encounter.patientIns())) throw new G4ResourceNotFoundException(G4ResourceNotFoundException.Resource.ENCOUNTER);
        var bundle = mapper.createObjectNode().put("resourceType", "Bundle").put("type", "searchset");
        var entries = bundle.putArray("entry");
        var patient = mapper.createObjectNode().put("resourceType", "Patient").put("id", PATIENT.patientReference());
        patient.putArray("identifier").addObject().put("value", PATIENT.patientIns());
        var stay = mapper.createObjectNode().put("resourceType", "Encounter").put("id", encounter.encounterId())
                .put("status", encounter.status());
        stay.putObject("subject").put("reference", "Patient/" + PATIENT.patientReference());
        stay.putObject("serviceProvider").put("reference", "Organization/" + encounter.hospitalId());
        entries.addObject().put("fullUrl", "Patient/" + PATIENT.patientReference()).set("resource", patient);
        entries.addObject().put("fullUrl", "Encounter/" + encounter.encounterId()).set("resource", stay);
        return bundle;
    }

    @Override public synchronized G4EncounterDto getEncounterById(String encounterId) {
        checkAvailable();
        G4EncounterDto encounter = encounterId == null ? null : ENCOUNTERS.get(encounterId);
        if (encounter == null && encounterId != null) encounter = additionalEncounters.get(encounterId);
        if (encounter == null) throw new G4ResourceNotFoundException(G4ResourceNotFoundException.Resource.ENCOUNTER);
        return encounter;
    }

    @Override public synchronized G4ClinicalSummaryDto getClinicalSummary(String encounterId) {
        getEncounterById(encounterId);
        return new G4ClinicalSummaryDto(encounterId, "Motif fictif de test", List.of("Diagnostic fictif"),
                List.of("Observation fictive"), List.of("Examen fictif"), List.of("Traitement fictif"), List.of(), List.of());
    }

    @Override public synchronized List<G4DocumentReferenceDto> getDocuments(String encounterId) {
        getEncounterById(encounterId);
        return documents.stream().filter(doc -> doc.encounterId().equals(encounterId)).toList();
    }

    @Override public synchronized G4DocumentReferenceDto getDocument(String encounterId, String documentId) {
        return getDocuments(encounterId).stream().filter(doc -> doc.documentId().equals(documentId)).findFirst()
                .orElseThrow(() -> new G4ResourceNotFoundException(G4ResourceNotFoundException.Resource.DOCUMENT));
    }

    @Override public synchronized G4DocumentReferenceDto saveDischargeReport(String encounterId, DischargeReportRequest request) {
        Objects.requireNonNull(request, "request");
        return save(encounterId, DocumentKind.REPORT);
    }
    @Override public synchronized G4DocumentReferenceDto saveDischargePrescription(String encounterId, DischargePrescriptionRequest request) {
        Objects.requireNonNull(request, "request");
        return save(encounterId, DocumentKind.PRESCRIPTION);
    }
    @Override public synchronized G4DocumentReferenceDto saveDischargeInstructions(String encounterId, DischargeInstructionsRequest request) {
        Objects.requireNonNull(request, "request");
        return save(encounterId, DocumentKind.INSTRUCTIONS);
    }

    private G4DocumentReferenceDto save(String encounterId, DocumentKind kind) {
        getEncounterById(encounterId);
        if (failedWrites.contains(kind)) throw new G4DocumentWriteException();
        int next = ++sequence;
        G4DocumentReferenceDto reference = new G4DocumentReferenceDto("DOC-" + kind + "-" + String.format(Locale.ROOT, "%03d", next),
                encounterId, "DISCHARGE_" + kind, "RECORDED", DOCUMENT_TIME.plusMillis(next - 1L));
        documents.add(reference);
        return reference;
    }

    private void checkAvailable() { if (unavailable) throw new DpiServiceUnavailableException(); }

    /** Simulation controls apply only to this in-memory mock instance. */
    public synchronized void setUnavailable(boolean unavailable) { this.unavailable = unavailable; }
    public synchronized void setWriteFailure(DocumentKind kind, boolean fail) {
        Objects.requireNonNull(kind, "kind");
        if (fail) failedWrites.add(kind); else failedWrites.remove(kind);
    }
    public synchronized void registerLocalEncounter(G4EncounterDto encounter) { additionalEncounters.put(encounter.encounterId(), encounter); }
    public synchronized void reset() { documents.clear(); additionalEncounters.clear(); failedWrites.clear(); unavailable = false; sequence = 0; }
}
