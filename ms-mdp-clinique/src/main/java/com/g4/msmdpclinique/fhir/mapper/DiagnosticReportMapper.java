package com.g4.msmdpclinique.fhir.mapper;

import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.web.dto.fhir.FhirDiagnosticReport;
import com.g4.msmdpclinique.web.dto.fhir.FhirTypes;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/** Aggregates laboratory observations and lab_report documents for a consultation. */
@Component
public class DiagnosticReportMapper {

    public Optional<FhirDiagnosticReport> toFhir(Consultation consultation) {
        List<FhirTypes.Reference> labResults = consultation.observations() == null ? List.of() :
                consultation.observations().stream()
                        .filter(o -> "laboratory".equalsIgnoreCase(o.category()))
                        .map(o -> FhirTypes.Reference.of("Observation/" + o.id()))
                        .toList();

        List<FhirTypes.Attachment> labDocs = consultation.attachedDocuments() == null ? List.of() :
                consultation.attachedDocuments().stream()
                        .filter(d -> "lab_report".equalsIgnoreCase(d.type()))
                        .map(d -> new FhirTypes.Attachment(
                                FhirMappingSupport.mimeTypeForFormat(d.format()),
                                d.storageKey() == null ? null : "/fhir/v1/mdp/files/" + d.storageKey(),
                                d.description()))
                        .toList();

        if (labResults.isEmpty() && labDocs.isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(new FhirDiagnosticReport(
                "DiagnosticReport",
                "diag-" + FhirMappingSupport.compactId(consultation.id()),
                "final",
                List.of(FhirTypes.CodeableConcept.ofCode("LAB")),
                FhirTypes.CodeableConcept.of("11502-2", "Laboratory report", "Rapport de biologie"),
                FhirMappingSupport.patientRef(consultation.patientId()),
                FhirMappingSupport.encounterRef(consultation.id()),
                FhirMappingSupport.formatInstant(consultation.startDate()),
                labResults.isEmpty() ? null : labResults,
                labDocs.isEmpty() ? null : labDocs));
    }
}
