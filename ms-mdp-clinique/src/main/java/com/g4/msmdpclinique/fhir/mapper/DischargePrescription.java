package com.g4.msmdpclinique.fhir.mapper;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.g4.msmdpclinique.entity.Consultation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * G5's discharge prescription as active prescriptions of the stay, one per medicine. G5's values are free text and
 * are kept as text: no ATC code, quantity or duration is read out of them.
 */
final class DischargePrescription {

    private static final Logger log = LoggerFactory.getLogger(DischargePrescription.class);

    private static final String SYSTEM = "urn:g5:discharge-document";
    private static final Pattern MARKER = Pattern.compile("(\\d{1,18}):PRESCRIPTION");
    private static final ZoneId MOROCCO = ZoneId.of("Africa/Casablanca");
    private static final List<String> DOSING = List.of("dosage", "pharmaceuticalForm", "dose", "frequency", "route",
            "duration", "quantity", "instructions", "medicationCode");

    private DischargePrescription() {
    }

    /**
     * @param documentReference the resource as sent: G5 writes one {@code identifier} object, not FHIR's list
     * @return G5's discharge id when this document is its discharge prescription, else null
     */
    static String dischargeId(Map<?, ?> documentReference) {
        if (documentReference.get("identifier") instanceof Map<?, ?> identifier
                && SYSTEM.equals(identifier.get("system"))) {
            Matcher marker = MARKER.matcher(String.valueOf(identifier.get("value")));
            return marker.matches() ? marker.group(1) : null;
        }
        return null;
    }

    /**
     * The ids are made from the discharge and the medicine's place in G5's list, so that the same discharge always
     * gives the same ones. A medicine without a name cannot be dispensed and is left to the visit report.
     *
     * @param departure the validity start; null when the message does not say
     */
    static List<Consultation.Prescription> of(String document, String dischargeId, Instant departure,
                                              ObjectMapper json) {
        JsonNode content;
        try {
            content = json.readTree(document);
        } catch (JsonProcessingException e) {
            log.warn("The prescription of discharge {} is not readable: only its text is kept", dischargeId);
            return List.of();
        }
        if (content == null || !content.path("prescriptionRequired").asBoolean(true)
                || !content.path("medications").isArray()) {
            return List.of();
        }
        LocalDate validityStart = departure == null ? null : LocalDate.ofInstant(departure, MOROCCO);
        List<Consultation.Prescription> prescriptions = new ArrayList<>();
        int position = 0;
        for (JsonNode medication : content.get("medications")) {
            position++;
            String name = text(medication, "medicationName");
            if (name == null) {
                log.warn("Medicine {} of discharge {} has no name: no prescription for it", position, dischargeId);
                continue;
            }
            String dosing = DOSING.stream()
                    .map(field -> {
                        String value = text(medication, field);
                        return value == null ? null : DischargeDocumentText.label(field) + " : " + value;
                    })
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining(" ; "));
            prescriptions.add(new Consultation.Prescription("pres-g5-%s-%02d".formatted(dischargeId, position), name,
                    null, dosing.isEmpty() ? null : dosing, null, null, null, null, validityStart, null, "active",
                    List.of()));
        }
        return prescriptions;
    }

    private static String text(JsonNode medication, String field) {
        JsonNode value = medication.path(field);
        String text = value.isNull() ? "" : value.asText().trim();
        return text.isEmpty() ? null : text;
    }
}
