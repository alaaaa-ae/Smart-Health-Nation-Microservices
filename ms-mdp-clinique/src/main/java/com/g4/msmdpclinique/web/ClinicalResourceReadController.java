package com.g4.msmdpclinique.web;

import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.entity.Patient;
import com.g4.msmdpclinique.fhir.mapper.AllergyIntoleranceMapper;
import com.g4.msmdpclinique.fhir.mapper.CompositionMapper;
import com.g4.msmdpclinique.fhir.mapper.ConditionMapper;
import com.g4.msmdpclinique.fhir.mapper.DiagnosticReportMapper;
import com.g4.msmdpclinique.fhir.mapper.DocumentReferenceMapper;
import com.g4.msmdpclinique.fhir.mapper.MedicationDispenseMapper;
import com.g4.msmdpclinique.fhir.mapper.MedicationRequestMapper;
import com.g4.msmdpclinique.fhir.mapper.ObservationMapper;
import com.g4.msmdpclinique.repository.ConsultationRepository;
import com.g4.msmdpclinique.service.PatientReadService;
import com.g4.msmdpclinique.web.dto.fhir.FhirBundle;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;

/** Remaining FHIR R4 clinical resource read endpoints (DPI_Reference.md §4.2). */
@RestController
public class ClinicalResourceReadController {

    private final PatientReadService patientReadService;
    private final ConsultationRepository consultations;
    private final ObservationMapper observationMapper;
    private final ConditionMapper conditionMapper;
    private final AllergyIntoleranceMapper allergyMapper;
    private final MedicationRequestMapper medicationRequestMapper;
    private final MedicationDispenseMapper medicationDispenseMapper;
    private final DiagnosticReportMapper diagnosticReportMapper;
    private final DocumentReferenceMapper documentReferenceMapper;
    private final CompositionMapper compositionMapper;

    public ClinicalResourceReadController(PatientReadService patientReadService,
                                          ConsultationRepository consultations,
                                          ObservationMapper observationMapper,
                                          ConditionMapper conditionMapper,
                                          AllergyIntoleranceMapper allergyMapper,
                                          MedicationRequestMapper medicationRequestMapper,
                                          MedicationDispenseMapper medicationDispenseMapper,
                                          DiagnosticReportMapper diagnosticReportMapper,
                                          DocumentReferenceMapper documentReferenceMapper,
                                          CompositionMapper compositionMapper) {
        this.patientReadService = patientReadService;
        this.consultations = consultations;
        this.observationMapper = observationMapper;
        this.conditionMapper = conditionMapper;
        this.allergyMapper = allergyMapper;
        this.medicationRequestMapper = medicationRequestMapper;
        this.medicationDispenseMapper = medicationDispenseMapper;
        this.diagnosticReportMapper = diagnosticReportMapper;
        this.documentReferenceMapper = documentReferenceMapper;
        this.compositionMapper = compositionMapper;
    }

    @GetMapping("/fhir/v1/mdp/Observation")
    public FhirBundle observations(
            @RequestParam("patient") String patientIdOrIns,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "code", required = false) String code) {
        Patient patient = requirePatient(patientIdOrIns);
        var items = consultations.findByPatientId(patient.id()).stream()
                .filter(c -> c.observations() != null)
                .flatMap(c -> c.observations().stream()
                        .filter(o -> category == null || category.isBlank() || category.equalsIgnoreCase(o.category()))
                        .filter(o -> code == null || code.isBlank() || code.equalsIgnoreCase(o.code()))
                        .map(o -> observationMapper.toFhir(o, patient.id(), c.id())))
                .toList();
        return FhirBundle.searchset(items);
    }

    @GetMapping("/fhir/v1/mdp/Condition")
    public FhirBundle conditions(@RequestParam("patient") String patientIdOrIns) {
        Patient patient = requirePatient(patientIdOrIns);
        List<Object> items = new java.util.ArrayList<>();
        if (patient.conditions() != null) {
            patient.conditions().stream()
                    .map(c -> conditionMapper.toFhir(c, patient.id()))
                    .forEach(items::add);
        }
        for (Consultation c : consultations.findByPatientId(patient.id())) {
            if (c.diagnoses() != null) {
                for (int i = 0; i < c.diagnoses().size(); i++) {
                    items.add(conditionMapper.toFhirDiagnosis(c.diagnoses().get(i), patient.id(), c.id(), i + 1));
                }
            }
        }
        return FhirBundle.searchset(items);
    }

    @GetMapping("/fhir/v1/mdp/AllergyIntolerance")
    public FhirBundle allergies(@RequestParam("patient") String patientIdOrIns) {
        Patient patient = requirePatient(patientIdOrIns);
        var items = patient.allergies() == null ? List.of() :
                patient.allergies().stream()
                        .map(a -> allergyMapper.toFhir(a, patient.id()))
                        .toList();
        return FhirBundle.searchset(items);
    }

    /** The second path is the one G2's pharmacy calls ({@code DispensationClients.FHIR_PATH} in their code). */
    @GetMapping({"/fhir/v1/mdp/MedicationRequest", "/fhir/v1/mdp/fhir/MedicationRequest"})
    public FhirBundle medicationRequests(
            @RequestParam("patient") String patientIdOrIns,
            @RequestParam(value = "status", required = false) String status) {
        Patient patient = requirePatient(patientIdOrIns);
        var items = consultations.findByPatientId(patient.id()).stream()
                .filter(c -> c.prescriptions() != null)
                .flatMap(c -> {
                    String authoredOn = c.startDate() == null ? null
                            : DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(c.startDate().atOffset(ZoneOffset.UTC));
                    String doctorInpe = c.doctor() == null ? null : c.doctor().inpe();
                    return c.prescriptions().stream()
                            .filter(p -> status == null || status.isBlank() || status.equalsIgnoreCase(p.status()))
                            .map(p -> medicationRequestMapper.toFhir(p, patient.id(), c.id(), authoredOn, doctorInpe));
                })
                .toList();
        return FhirBundle.searchset(items);
    }

    @GetMapping("/fhir/v1/mdp/MedicationDispense")
    public FhirBundle medicationDispenses(@RequestParam("patient") String patientIdOrIns) {
        Patient patient = requirePatient(patientIdOrIns);
        var items = consultations.findByPatientId(patient.id()).stream()
                .filter(c -> c.prescriptions() != null)
                .flatMap(c -> c.prescriptions().stream()
                        .filter(p -> p.dispensations() != null)
                        .flatMap(p -> p.dispensations().stream()
                                .map(d -> medicationDispenseMapper.toFhir(d, p, patient.id()))))
                .toList();
        return FhirBundle.searchset(items);
    }

    @GetMapping("/fhir/v1/mdp/DiagnosticReport")
    public FhirBundle diagnosticReports(@RequestParam("patient") String patientIdOrIns) {
        Patient patient = requirePatient(patientIdOrIns);
        var items = consultations.findByPatientId(patient.id()).stream()
                .map(diagnosticReportMapper::toFhir)
                .flatMap(Optional::stream)
                .toList();
        return FhirBundle.searchset(items);
    }

    @GetMapping("/fhir/v1/mdp/DocumentReference")
    public FhirBundle documentReferences(
            @RequestParam("patient") String patientIdOrIns,
            @RequestParam(value = "type", required = false) String type) {
        Patient patient = requirePatient(patientIdOrIns);
        var items = consultations.findByPatientId(patient.id()).stream()
                .filter(c -> c.attachedDocuments() != null)
                .flatMap(c -> c.attachedDocuments().stream()
                        .filter(d -> type == null || type.isBlank() || type.equalsIgnoreCase(d.type()))
                        .map(d -> documentReferenceMapper.toFhir(d, patient.id(), c.id())))
                .toList();
        return FhirBundle.searchset(items);
    }

    @GetMapping("/fhir/v1/mdp/Composition")
    public FhirBundle compositions(@RequestParam("patient") String patientIdOrIns) {
        Patient patient = requirePatient(patientIdOrIns);
        var items = consultations.findByPatientId(patient.id()).stream()
                .map(compositionMapper::toFhir)
                .flatMap(Optional::stream)
                .toList();
        return FhirBundle.searchset(items);
    }

    private Patient requirePatient(String patientIdOrIns) {
        if (patientIdOrIns == null || patientIdOrIns.isBlank()) {
            throw new BadRequestException("Le paramètre patient est obligatoire.");
        }
        return patientReadService.getByIdOrIns(patientIdOrIns.trim());
    }
}
