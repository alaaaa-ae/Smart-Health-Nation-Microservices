package com.g4.msmdpclinique.fhir.mapper;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.util.Map.entry;

/**
 * G5 sends its discharge documents as JSON, field by field. This turns one into the labelled lines a reader of
 * the visit report can follow. A field we have no label for is kept under its own name.
 */
final class DischargeDocumentText {

    /** G5's own bookkeeping: nothing a doctor or a patient reads. */
    private static final Set<String> HIDDEN = Set.of("id", "jobId", "patientIns", "encounterId", "dischargeId",
            "status", "progressPercentage", "medicalDecisionStatus", "localSimulation", "publishedToG4");

    /** Scribe wraps its report in {@code draft}: its fields are listed as the document's own. */
    private static final String WRAPPER = "draft";

    private static final Map<String, String> LABELS = Map.ofEntries(
            entry("validatedBy", "Validé par"),
            entry("completedBy", "Validé par"),
            entry("validatedAt", "Validé le"),
            entry("medicalValidatedAt", "Validé le"),
            // Report written by Scribe
            entry("motif_consultation", "Motif de consultation"),
            entry("histoire_clinique", "Histoire de la maladie"),
            entry("antecedents_allergies", "Antécédents et allergies"),
            entry("examen_observations", "Examen clinique"),
            entry("examens_complementaires", "Examens complémentaires"),
            entry("evaluation_diagnostic", "Évaluation et diagnostic"),
            entry("traitement_conduite", "Prise en charge et conduite à tenir"),
            entry("recommandations_suivi", "Recommandations et suivi"),
            entry("conclusion_clinique", "Conclusion clinique"),
            // Report written in G5's discharge service
            entry("admissionReason", "Motif d'admission"),
            entry("mainDiagnosis", "Diagnostic principal"),
            entry("associatedDiagnoses", "Diagnostics associés"),
            entry("hospitalizationSummary", "Résumé de l'hospitalisation"),
            entry("examinations", "Examens"),
            entry("treatments", "Traitements"),
            entry("clinicalEvolution", "Évolution clinique"),
            entry("dischargeCondition", "État à la sortie"),
            entry("conclusion", "Conclusion"),
            // Prescription
            entry("prescriptionRequired", "Ordonnance nécessaire"),
            entry("medications", "Médicaments"),
            entry("medicationName", "Médicament"),
            entry("medicationCode", "Code"),
            entry("dosage", "Dosage"),
            entry("pharmaceuticalForm", "Forme"),
            entry("dose", "Dose"),
            entry("frequency", "Fréquence"),
            entry("route", "Voie"),
            entry("duration", "Durée"),
            entry("quantity", "Quantité"),
            entry("instructions", "Instructions"),
            entry("generalInstructions", "Consignes générales"),
            entry("justification", "Justification"),
            // Instructions to the patient
            entry("generalRecommendations", "Recommandations générales"),
            entry("activityRecommendations", "Activité"),
            entry("dietaryRecommendations", "Alimentation"),
            entry("homeCare", "Soins à domicile"),
            entry("precautions", "Précautions"),
            entry("warningSigns", "Signes d'alerte"),
            entry("complicationAction", "En cas de complication"),
            entry("followUpRequired", "Suivi nécessaire"),
            entry("followUpDepartment", "Service de suivi"),
            entry("followUpProvider", "Médecin de suivi"),
            entry("followUpDate", "Date de suivi"),
            entry("followUpInstructions", "Consignes de suivi"),
            entry("followUpExaminations", "Examens de suivi"),
            entry("additionalInstructions", "Autres consignes"),
            entry("noFollowUpJustification", "Absence de suivi : justification"),
            // Discharge decision
            entry("observations", "Observations"));

    private DischargeDocumentText() {
    }

    /** @return the French label of a field of G5's documents, else its own name */
    static String label(String field) {
        return LABELS.getOrDefault(field, field);
    }

    /** @return the labelled lines, or the document as sent when it is not a JSON object with something in it */
    static String of(String document, ObjectMapper json) {
        try {
            JsonNode root = json.readTree(document);
            if (root != null && root.isObject()) {
                List<String> lines = lines(root);
                if (!lines.isEmpty()) {
                    return String.join("\n", lines);
                }
            }
        } catch (JsonProcessingException e) {
            // Not JSON after all: kept as it came rather than lost.
        }
        return document;
    }

    private static List<String> lines(JsonNode object) {
        List<String> lines = new ArrayList<>();
        object.properties().forEach(field -> {
            String name = field.getKey();
            JsonNode value = field.getValue();
            if (HIDDEN.contains(name)) {
                return;
            }
            if (WRAPPER.equals(name) && value.isObject()) {
                lines.addAll(lines(value));
                return;
            }
            String label = LABELS.getOrDefault(name, name);
            if (value.isObject() || value.isArray()) {
                List<String> inner = value.isObject() ? lines(value) : items(value);
                if (!inner.isEmpty()) {
                    lines.add(label + " :");
                    inner.forEach(line -> lines.add("  " + line));
                }
            } else if (!scalar(value).isEmpty()) {
                lines.add(label + " : " + scalar(value));
            }
        });
        return lines;
    }

    private static List<String> items(JsonNode array) {
        List<String> lines = new ArrayList<>();
        for (JsonNode item : array) {
            List<String> inner = item.isObject() ? lines(item)
                    : item.isArray() ? items(item)
                    : scalar(item).isEmpty() ? List.of() : List.of(scalar(item));
            for (int i = 0; i < inner.size(); i++) {
                lines.add((i == 0 ? "- " : "  ") + inner.get(i));
            }
        }
        return lines;
    }

    private static String scalar(JsonNode value) {
        if (value.isNull()) {
            return "";
        }
        if (value.isBoolean()) {
            return value.booleanValue() ? "oui" : "non";
        }
        return value.asText().strip();
    }
}
