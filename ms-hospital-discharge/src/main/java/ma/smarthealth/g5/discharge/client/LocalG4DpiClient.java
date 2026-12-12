package ma.smarthealth.g5.discharge.client;

import ma.smarthealth.g5.discharge.dto.CreateEncounterRequest;
import ma.smarthealth.g5.discharge.dto.EncounterSummaryDto;
import ma.smarthealth.g5.discharge.dto.PatientSummaryDto;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.smarthealth.g5.discharge.exception.ApiException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.Profile;
import ma.smarthealth.g5.discharge.client.g4.MockG4DpiClient;
import ma.smarthealth.g5.discharge.client.g4.G4ResourceNotFoundException;
import ma.smarthealth.g5.discharge.client.g4.dto.*;
import ma.smarthealth.g5.discharge.dto.request.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Local G4 adapter for standalone local development and testing.
 * Uses strictly fictional TEST-INS / ENC-DEMO records.
 */
@Component
@ConditionalOnProperty(name="discharge.g4.mode", havingValue="mock")
@Profile("local & !mysql & !prod & !production")
public class LocalG4DpiClient implements G4DpiClient {

    private final MockG4DpiClient medical = new MockG4DpiClient();

    private static final String SOURCE = "LOCAL_ADAPTER";
    private final AtomicInteger encounterSeq = new AtomicInteger(100);
    private final ObjectMapper mapper = new ObjectMapper();

    private final Map<String, PatientSummaryDto> patients = Map.of(
        "TEST-INS-001", new PatientSummaryDto("TEST-INS-001", "Alaoui", "Salma", "F", "1990-05-14", SOURCE),
        "TEST-INS-002", new PatientSummaryDto("TEST-INS-002", "Bennani", "Karim", "M", "1978-11-02", SOURCE),
        "TEST-INS-003", new PatientSummaryDto("TEST-INS-003", "El Idrissi", "Nadia", "F", "1985-03-22", SOURCE)
    );

    private final List<EncounterSummaryDto> encounters = new CopyOnWriteArrayList<>(List.of(
        new EncounterSummaryDto(
            "ENC-001", "TEST-INS-001", "IMP", "in-progress", "Hospitalisation fictive de démonstration",
            Instant.parse("2026-12-01T08:00:00Z"), null, "TEST-INPE-001", "Médecin fictif",
            "HOSP-001", "Hôpital Démo Tanger", List.of(), SOURCE
        ),
        new EncounterSummaryDto(
            "ENC-DEMO-001", "TEST-INS-001", "IMP", "in-progress",
            "Hospitalisation cardiologie — suivi HTA",
            Instant.now().minus(3, ChronoUnit.DAYS), null,
            "TEST-INPE-001", "Dr. Youssef Bennani",
            "CHU-TET-01", "CHU Mohammed VI — Tétouan",
            List.of("Électrocardiogramme (ECG)", "Bilan biologique complet"),
            SOURCE
        ),
        new EncounterSummaryDto(
            "ENC-DEMO-002", "TEST-INS-002", "IMP", "in-progress",
            "Chirurgie ambulatoire — suture et surveillance",
            Instant.now().minus(2, ChronoUnit.DAYS), null,
            "TEST-INPE-002", "Dr. Amina Tazi",
            "CHU-TET-01", "CHU Mohammed VI — Tétouan",
            List.of("Suture de plaie superficielle"),
            SOURCE
        ),
        new EncounterSummaryDto(
            "ENC-DEMO-003", "TEST-INS-003", "AMB", "finished",
            "Consultation de médecine générale",
            Instant.now().minus(5, ChronoUnit.DAYS), Instant.now().minus(5, ChronoUnit.DAYS).plus(30, ChronoUnit.MINUTES),
            "TEST-INPE-001", "Dr. Youssef Bennani",
            "CHU-TET-01", "CHU Mohammed VI — Tétouan",
            List.of(),
            SOURCE
        )
    ));

    @Override public G4PatientDto getPatientByIns(String ins) {
        return findPatientByIns(ins).map(p -> new G4PatientDto(p.ins(), p.ins(), p.prenom(), p.nom(),
                p.birthDate() == null || p.birthDate().isBlank() ? null : java.time.LocalDate.parse(p.birthDate()), p.gender()))
                .orElseThrow(() -> new G4ResourceNotFoundException(G4ResourceNotFoundException.Resource.PATIENT));
    }
    @Override public JsonNode getEverythingBundle(String ins, String encounterId) {
        var patient = getPatientByIns(ins);
        var encounter = findEncountersByPatientIns(ins).stream()
                .filter(value -> encounterId.equals(value.encounterId()))
                .findFirst().orElseThrow(() -> new G4ResourceNotFoundException(G4ResourceNotFoundException.Resource.ENCOUNTER));
        var bundle = mapper.createObjectNode().put("resourceType", "Bundle").put("type", "searchset");
        var entries = bundle.putArray("entry");
        var p = mapper.createObjectNode().put("resourceType", "Patient").put("id", patient.patientReference());
        p.putArray("identifier").addObject().put("value", patient.patientIns());
        var e = mapper.createObjectNode().put("resourceType", "Encounter").put("id", encounter.encounterId())
                .put("status", encounter.status());
        e.putObject("subject").put("reference", "Patient/" + patient.patientReference());
        e.putObject("serviceProvider").put("reference", "Organization/" + encounter.hospitalId());
        entries.addObject().put("fullUrl", "Patient/" + patient.patientReference()).set("resource", p);
        entries.addObject().put("fullUrl", "Encounter/" + encounter.encounterId()).set("resource", e);
        return bundle;
    }
    @Override public G4EncounterDto getEncounterById(String id) {
        var match = findEncounterById(id);
        if (match.isEmpty()) return medical.getEncounterById(id);
        var e = match.get();
        return new G4EncounterDto(e.encounterId(), e.patientIns(), e.hospitalId(), e.doctorInpe(), "ENC-001".equals(e.encounterId()) ? "Cardiologie" : null,
                e.encounterClass(), e.status(), e.startDate(), e.endDate());
    }
    private void registerMedicalEncounter(String id) {
        if (findEncounterById(id).isPresent()) medical.registerLocalEncounter(getEncounterById(id));
    }
    @Override public G4ClinicalSummaryDto getClinicalSummary(String id) { registerMedicalEncounter(id); return medical.getClinicalSummary(id); }
    @Override public List<G4DocumentReferenceDto> getDocuments(String id) { registerMedicalEncounter(id); return medical.getDocuments(id); }
    @Override public G4DocumentReferenceDto getDocument(String id, String doc) { registerMedicalEncounter(id); return medical.getDocument(id, doc); }
    @Override public G4DocumentReferenceDto saveDischargeReport(String id, DischargeReportRequest request) { registerMedicalEncounter(id); return medical.saveDischargeReport(id, request); }
    @Override public G4DocumentReferenceDto saveDischargePrescription(String id, DischargePrescriptionRequest request) { registerMedicalEncounter(id); return medical.saveDischargePrescription(id, request); }
    @Override public G4DocumentReferenceDto saveDischargeInstructions(String id, DischargeInstructionsRequest request) { registerMedicalEncounter(id); return medical.saveDischargeInstructions(id, request); }

    @Override
    public Optional<PatientSummaryDto> findPatientByIns(String ins) {
        if (ins == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(patients.get(ins.trim().toUpperCase()));
    }

    @Override
    public List<EncounterSummaryDto> findEncountersByPatientIns(String ins) {
        if (ins == null) {
            return List.of();
        }
        String normalized = ins.trim().toUpperCase();
        return encounters.stream()
            .filter(e -> e.patientIns().equalsIgnoreCase(normalized))
            .toList();
    }

    @Override
    public Optional<EncounterSummaryDto> findEncounterById(String encounterId) {
        if (encounterId == null) {
            return Optional.empty();
        }
        return encounters.stream()
            .filter(e -> e.encounterId().equalsIgnoreCase(encounterId.trim()))
            .findFirst();
    }

    @Override
    public EncounterSummaryDto createEncounter(CreateEncounterRequest request, String hospitalId) {
        String ins = request.patientIns().trim().toUpperCase();
        if (!patients.containsKey(ins)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "PATIENT_NOT_FOUND", "Aucun patient trouvé pour l'INS " + ins);
        }
        String id = "ENC-DEMO-" + encounterSeq.incrementAndGet();
        EncounterSummaryDto created = new EncounterSummaryDto(
            id, ins, request.encounterClass().trim().toUpperCase(), "in-progress",
            request.motif().trim(), Instant.now(), null,
            request.doctorInpe().trim(), request.doctorInpe().trim(),
            hospitalId, hospitalId, List.of(), SOURCE
        );
        encounters.add(0, created);
        return created;
    }

    @Override
    public synchronized boolean closeEncounter(String encounterId) {
        if (encounterId == null || encounterId.toUpperCase().endsWith("-SYNCFAIL")) return false;
        for (int i=0;i<encounters.size();i++) {
            var e=encounters.get(i);
            if (e.encounterId().equalsIgnoreCase(encounterId.trim())) {
                if (!"finished".equals(e.status())) encounters.set(i,new EncounterSummaryDto(e.encounterId(),e.patientIns(),e.encounterClass(),"finished",e.motif(),e.startDate(),Instant.now(),e.doctorInpe(),e.doctorName(),e.hospitalId(),e.hospitalName(),e.procedureLabels(),e.dataSource()));
                return true;
            }
        }
        return false;
    }
}
