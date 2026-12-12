package ma.smarthealth.g5.discharge.service;

import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import ma.smarthealth.g5.discharge.client.g4.dto.G4PatientDto;
import ma.smarthealth.g5.discharge.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Builds a departure snapshot; only the selected Encounter copy is marked finished. */
@Component
public class FinalDischargeBundleBuilder {
    private final ObjectMapper mapper;

    public FinalDischargeBundleBuilder(ObjectMapper mapper) { this.mapper = mapper; }

    public String build(long dischargeId, String patientIns, String encounterId, String hospitalId,
            Instant departedAt, JsonNode source, G4PatientDto patient, List<ClinicalDocument> documents,
            String doctorInpe) {
        // The resulting JSON is persisted once by the service under the workflow lock.
        // Replays use that JSON, including these IDs, rather than rebuilding resources.
        String namespace = UUID.randomUUID().toString();
        if (source == null || !"Bundle".equals(text(source, "resourceType"))
                || !List.of("searchset", "collection").contains(text(source, "type"))
                || hasNextPage(source)) {
            throw g4Incomplete("G4 n'a pas retournÃ© un Bundle $everything complet.");
        }
        String patientId = patient.patientReference();
        Map<String, ObjectNode> resources = new LinkedHashMap<>();
        List<ObjectNode> originalEntries = new ArrayList<>();
        Set<String> sourceFullUrls = new HashSet<>();
        JsonNode entries = source.path("entry");
        if (!entries.isArray()) throw g4Incomplete("Le Bundle G4 ne contient pas ses entrÃ©es.");
        for (JsonNode entry : entries) {
            JsonNode resourceNode = entry.path("resource");
            String type = text(resourceNode, "resourceType");
            String id = text(resourceNode, "id");
            if (type == null || id == null || id.isBlank() || !resourceNode.isObject()) {
                throw g4Incomplete("Une ressource du Bundle G4 n'a pas de type ou d'identifiant.");
            }
            String key = type + "/" + id;
            ObjectNode resource = (ObjectNode) resourceNode;
            ObjectNode prior = resources.putIfAbsent(key, resource);
            if (prior != null && !prior.equals(resource)) {
                throw g4Incomplete("G4 a retournÃ© deux versions contradictoires de " + key + ".");
            }
            if (prior == null) {
                String fullUrl = text(entry, "fullUrl");
                if (fullUrl != null && !fullUrl.isBlank() && !validFullUrl(fullUrl, type, id)) {
                    throw g4Incomplete("G4 a retournÃ© un Bundle.fullUrl invalide pour " + key + ".");
                }
                if (fullUrl != null && !fullUrl.isBlank() && !sourceFullUrls.add(fullUrl)) {
                    throw g4Incomplete("G4 a retournÃ© une URL de Bundle dupliquÃ©e.");
                }
                originalEntries.add(entry.isObject() ? (ObjectNode) entry : null);
            }
        }
        String patientKey = "Patient/" + patientId;
        String encounterKey = "Encounter/" + encounterId;
        ObjectNode g4Patient = resources.get(patientKey);
        ObjectNode encounter = resources.get(encounterKey);
        if (g4Patient == null || !hasIdentifier(g4Patient, patientIns)) {
            throw g4Incomplete("Le Patient INS attendu est absent du Bundle G4.");
        }
        if (encounter == null || !referenceMatches(encounter.path("subject").path("reference"), patientKey)) {
            throw g4Incomplete("L'Encounter attendu est absent ou rattachÃ© Ã  un autre patient dans G4.");
        }
        if (!referenceMatches(encounter.path("serviceProvider").path("reference"), "Organization/" + hospitalId)) {
            throw g4Incomplete("L'Ã©tablissement de l'Encounter G4 ne correspond pas au dossier Discharge.");
        }

        ObjectNode bundle = JsonNodeFactory.instance.objectNode();
        bundle.put("resourceType", "Bundle");
        bundle.put("type", "collection");
        bundle.put("id", namespace);
        bundle.put("timestamp", Instant.now().toString());
        bundle.putObject("identifier").put("system", "urn:g5:discharge-bundle").put("value", namespace);
        if (source.path("meta").isObject()) bundle.set("meta", source.path("meta").deepCopy());
        ArrayNode outputEntries = bundle.putArray("entry");
        List<String> sectionReferences = new ArrayList<>();

        String compositionId = resourceId(namespace, "composition");
        ObjectNode composition = composition(namespace, patientKey, encounterKey, hospitalId,
                doctorInpe, departedAt);
        addEntry(outputEntries, "urn:uuid:" + compositionId, composition);

        for (ObjectNode sourceEntry : originalEntries) {
            if (sourceEntry == null) continue;
            ObjectNode entry = sourceEntry.deepCopy();
            JsonNode resourceNode = entry.path("resource");
            String resourceType = text(resourceNode, "resourceType");
            String id = text(resourceNode, "id");
            if ("Encounter".equals(resourceType) && encounterId.equals(id)) {
                finishEncounterCopy((ObjectNode) resourceNode, departedAt);
            }
            String fullUrl = text(entry, "fullUrl");
            if (fullUrl == null || fullUrl.isBlank() || !fullUrl.contains(":")) {
                fullUrl = "urn:uuid:" + resourceId(namespace, "g4:" + resourceType + ":" + id);
            }
            entry.put("fullUrl", fullUrl);
            outputEntries.add(entry);
            sectionReferences.add(resourceType + "/" + id);
        }

        List<String> dischargeReferences = new ArrayList<>();
        for (ClinicalDocument document : documents) {
            String id = resourceId(namespace, document.kind());
            ObjectNode reference = documentReference(namespace, id, patientKey, encounterKey,
                    hospitalId, document);
            addEntry(outputEntries, "urn:uuid:" + id, reference);
            String ref = "DocumentReference/" + id;
            dischargeReferences.add(ref);
            sectionReferences.add(ref);
        }
        // The composition is included in a collection Bundle and points to every preserved G4 resource
        // and each validated G5 document. One section keeps the source snapshot intact and explicit.
        ArrayNode compositionSections = composition.putArray("section");
        ObjectNode section = compositionSections.addObject();
        section.putObject("title").put("text", "Dossier complet et documents de sortie validÃ©s");
        ArrayNode sectionEntries = section.putArray("entry");
        sectionReferences.stream().distinct().forEach(reference ->
                sectionEntries.addObject().put("reference", reference));
        if (dischargeReferences.size() != documents.size()) {
            throw new IllegalStateException("A discharge document was not included in the prepared Bundle");
        }
        try {
            return mapper.writeValueAsString(bundle);
        } catch (JsonProcessingException exception) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "FINAL_BUNDLE_SERIALIZATION_FAILED", "Unable to serialize the final FHIR Bundle");
        }
    }

    private ObjectNode composition(String namespace, String patient, String encounter, String hospital,
            String doctor, Instant departedAt) {
        ObjectNode composition = JsonNodeFactory.instance.objectNode();
        composition.put("resourceType", "Composition");
        composition.put("id", resourceId(namespace, "composition"));
        composition.put("status", "final");
        composition.putObject("identifier").put("system", "urn:g5:discharge-composition")
                .put("value", namespace);
        composition.putObject("type").putArray("coding").addObject()
                .put("system", "http://loinc.org").put("code", "48423-8").put("display", "Discharge summary");
        composition.put("date", departedAt.toString());
        composition.put("title", "Final discharge dossier");
        composition.putObject("subject").put("reference", patient);
        composition.putObject("encounter").put("reference", encounter);
        composition.putObject("custodian").put("reference", "Organization/" + hospital);
        composition.putArray("author").addObject().put("reference", "Practitioner/" + doctor);
        composition.putArray("attester").addObject().put("mode", "official").put("time", departedAt.toString())
                .putObject("party").put("reference", "Practitioner/" + doctor);
        composition.putArray("extension").addObject()
                .put("url", "urn:g5:discharge:event-type").put("valueCode", "DEPARTURE_CONFIRMED_G5");
        return composition;
    }

    private ObjectNode documentReference(String namespace, String id, String patient, String encounter,
            String hospital, ClinicalDocument document) {
        ObjectNode reference = JsonNodeFactory.instance.objectNode();
        reference.put("resourceType", "DocumentReference");
        reference.put("id", id);
        reference.put("status", "current");
        reference.put("docStatus", "final");
        reference.putArray("identifier").addObject().put("system", "urn:g5:discharge-document")
                .put("value", namespace + ":" + document.kind());
        reference.putObject("type").put("text", document.title());
        reference.put("date", document.authoredAt().toString());
        reference.putObject("subject").put("reference", patient);
        reference.putArray("author").addObject().put("reference", "Practitioner/" + document.author());
        reference.putObject("authenticator").put("reference", "Practitioner/" + document.author());
        reference.putArray("extension").addObject().put("url", "urn:g5:validated-by")
                .put("valueString", document.validatorId());
        reference.putObject("custodian").put("reference", "Organization/" + hospital);
        reference.putObject("context").putArray("encounter").addObject().put("reference", encounter);
        reference.putArray("content").addObject().putObject("attachment")
                .put("contentType", "application/json")
                .put("title", document.title())
                .put("data", Base64.getEncoder().encodeToString(document.content().getBytes(StandardCharsets.UTF_8)));
        return reference;
    }

    private void addEntry(ArrayNode entries, String fullUrl, ObjectNode resource) {
        for (JsonNode prior : entries) {
            if (fullUrl.equals(text(prior, "fullUrl"))) {
                throw g4Incomplete("Un fullUrl de G4 entre en conflit avec un document G5.");
            }
        }
        ObjectNode entry = entries.addObject();
        entry.put("fullUrl", fullUrl);
        entry.set("resource", resource);
    }

    private boolean hasIdentifier(JsonNode patient, String ins) {
        JsonNode identifiers = patient.path("identifier");
        if (!identifiers.isArray()) return false;
        for (JsonNode identifier : identifiers) if (ins.equals(text(identifier, "value"))) return true;
        return false;
    }

    private boolean referenceMatches(JsonNode reference, String expected) {
        String value = reference.isTextual() ? reference.asText() : null;
        return value != null && (value.equals(expected) || value.endsWith("/" + expected));
    }

    private boolean hasNextPage(JsonNode bundle) {
        JsonNode links = bundle.path("link");
        if (!links.isArray()) return false;
        for (JsonNode link : links) if ("next".equals(text(link, "relation"))) return true;
        return false;
    }

    private String resourceId(String namespace, String kind) {
        return UUID.nameUUIDFromBytes(("g5-discharge:" + namespace + ":" + kind).getBytes(StandardCharsets.UTF_8)).toString();
    }

    private void finishEncounterCopy(ObjectNode encounter, Instant departedAt) {
        if (departedAt == null || "cancelled".equals(text(encounter, "status"))) {
            throw g4Incomplete("A confirmed departure and a non-cancelled Encounter are required.");
        }
        JsonNode period = encounter.get("period");
        if (period != null && !period.isObject() && !period.isNull()) {
            throw g4Incomplete("Invalid Encounter.period.");
        }
        String start = text(encounter.path("period"), "start");
        if (start != null) {
            try {
                if (departedAt.isBefore(Instant.parse(start))) {
                    throw g4Incomplete("Departure precedes Encounter.period.start.");
                }
            } catch (java.time.format.DateTimeParseException exception) {
                throw g4Incomplete("Encounter.period.start must contain a complete timestamp with timezone.");
            }
        }
        ObjectNode endPeriod = period instanceof ObjectNode object ? object : encounter.putObject("period");
        endPeriod.put("end", departedAt.toString());
        encounter.put("status", "finished");
    }

    private boolean validFullUrl(String fullUrl, String resourceType, String id) {
        try {
            URI uri = URI.create(fullUrl);
            if (!uri.isAbsolute()) return true; // normalized to urn:uuid in the output Bundle
            if ("urn".equalsIgnoreCase(uri.getScheme())) return fullUrl.startsWith("urn:uuid:");
            return ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getRawPath() != null && uri.getRawPath().endsWith("/" + resourceType + "/" + id);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : null;
    }

    private ApiException g4Incomplete(String detail) {
        return new ApiException(HttpStatus.BAD_GATEWAY, "G4_BUNDLE_INCOMPLETE", detail);
    }

    public record ClinicalDocument(String kind, String title, String content, String author,
            Instant authoredAt, String validatorId) {}
}

