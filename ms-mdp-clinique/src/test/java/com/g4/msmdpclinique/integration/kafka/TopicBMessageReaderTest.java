package com.g4.msmdpclinique.integration.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.fhir.mapper.DischargeBundleMapper;
import com.g4.msmdpclinique.fhir.mapper.DocumentReferenceMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** G5's sample payload (the fixture), and variations of it, read into our own entities. */
class TopicBMessageReaderTest {

    /** Not findAndRegisterModules(): the embedded broker puts jackson-module-scala on the test classpath. */
    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule());

    private final TopicBMessageReader reader = new TopicBMessageReader(JSON, new DischargeBundleMapper(JSON));

    /** The committed fixture, changed by {@code change}. */
    static String mutated(Consumer<ObjectNode> change) {
        try (var fixture = new ClassPathResource("topic-b/discharge-finalized.json").getInputStream()) {
            ObjectNode message = (ObjectNode) JSON.readTree(fixture);
            change.accept(message);
            return JSON.writeValueAsString(message);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void g5sSampleIsRead() {
        TopicBMessageReader.Finalized message = reader.read(mutated(m -> { }));

        assertThat(message.eventId()).isEqualTo("g5-discharge-900001-finalized-v1");
        DischargeBundleMapper.Discharge discharge = message.discharge();
        assertThat(discharge.patient().id()).isEqualTo("patient-demo-01");
        assertThat(discharge.patient().ins()).isEqualTo("INS-FICTIF-001");
        // What the Bundle does not say stays null, so that it does not replace what is stored.
        assertThat(discharge.patient().nom()).isNull();
        assertThat(discharge.patient().gender()).isNull();
        assertThat(discharge.patient().birthDate()).isNull();
        assertThat(discharge.active()).isNull();
        assertThat(discharge.attachments()).isEmpty();
        assertThat(discharge.consultations()).singleElement().satisfies(consultation -> {
            assertThat(consultation.id()).isEqualTo("encounter-demo-01");
            assertThat(consultation.patientId()).isEqualTo("patient-demo-01");
            assertThat(consultation.status()).isEqualTo("finished");
            assertThat(consultation.encounterClass()).isEqualTo("IMP");
            assertThat(consultation.startDate()).isNull();
            assertThat(consultation.prescriptions()).isNull();
            assertThat(consultation.compteRendu()).satisfies(report -> {
                assertThat(report.title()).isEqualTo("Compte rendu médical validé");
                assertThat(report.status()).isEqualTo("final");
                assertThat(report.validatedAt()).isEqualTo(Instant.parse("2026-12-09T12:00:00Z"));
                assertThat(report.sections()).extracting(Consultation.Section::text)
                        .containsExactly("Document fictif");
            });
        });
    }

    @Test
    void demographicsAndThePeriodAreMappedWhenTheyAreThere() {
        DischargeBundleMapper.Discharge discharge = reader.read(mutated(m -> {
            ObjectNode patient = resource(m, 0);
            patient.put("gender", "female").put("birthDate", "1990-05-14").put("active", false);
            patient.putArray("name").addObject().put("family", "Alaoui").putArray("given").add("Salma");
            patient.putArray("telecom").addObject().put("system", "phone").put("value", "+212600000000");
            patient.putArray("address").addObject().put("city", "Rabat").putArray("line").add("12 rue des Orangers");
            ((ArrayNode) patient.get("identifier")).insertObject(0).put("system", "urn:ma:cin").put("value", "L1");
            resource(m, 1).putObject("period").put("start", "2026-12-07T09:00:00+01:00");
        })).discharge();

        assertThat(discharge.patient().ins()).isEqualTo("INS-FICTIF-001");
        assertThat(discharge.patient().cin()).isEqualTo("L1");
        assertThat(discharge.patient().nom()).isEqualTo("Alaoui");
        assertThat(discharge.patient().prenom()).isEqualTo("Salma");
        assertThat(discharge.patient().gender()).isEqualTo("F");
        assertThat(discharge.patient().birthDate()).isEqualTo(LocalDate.of(1990, 5, 14));
        assertThat(discharge.patient().phoneNumber()).isEqualTo("+212600000000");
        assertThat(discharge.patient().ville()).isEqualTo("Rabat");
        assertThat(discharge.patient().address()).isEqualTo("12 rue des Orangers");
        assertThat(discharge.active()).isFalse();
        assertThat(discharge.consultations().get(0).startDate()).isEqualTo(Instant.parse("2026-12-07T08:00:00Z"));
    }

    @Test
    void everyTextDocumentIsASectionAndFilesAreAttachments() {
        DischargeBundleMapper.Discharge discharge = reader.read(mutated(m -> {
            document(m, "consignes-01", "text/plain; charset=utf-8", "Repos").put("title", "Consignes");
            document(m, "ordonnance-01", "application/pdf", "%PDF-1.4");
            document(m, "courrier-01", "application/msword", "bytes");
        })).discharge();

        assertThat(discharge.consultations().get(0).compteRendu().sections())
                .extracting(Consultation.Section::title).containsExactly("Compte rendu médical validé", "Consignes");
        assertThat(discharge.attachments()).extracting(DischargeBundleMapper.Attachment::id)
                .containsExactly("ordonnance-01", "courrier-01");
        assertThat(discharge.attachments().get(0)).satisfies(file -> {
            assertThat(file.consultationId()).isEqualTo("encounter-demo-01");
            assertThat(file.format()).isEqualTo("pdf");
            assertThat(file.type()).isEqualTo("other");
            assertThat(file.content()).asString(StandardCharsets.UTF_8).isEqualTo("%PDF-1.4");
        });
        // A format we do not keep is listed, without a file.
        assertThat(discharge.attachments().get(1).content()).isNull();
    }

    /** The four documents as G5's publisher builds them: JSON, typed in words, each naming its encounter. */
    @Test
    void g5sJsonDocumentsBecomeReadableSections() {
        DischargeBundleMapper.Discharge discharge = reader.read(mutated(m -> {
            entries(m).remove(2);
            g5Document(m, "report", "Compte rendu médical validé", """
                    {"jobId":"j-1","patientIns":"INS-FICTIF-001","encounterId":"encounter-demo-01",
                     "validatedBy":"INPE000000001","validatedAt":"2026-12-09T11:00:00Z",
                     "draft":{"motif_consultation":"Douleur thoracique","conclusion_clinique":"Sortie autorisée"}}""");
            g5Document(m, "prescription", "Ordonnance de sortie", """
                    {"prescriptionRequired":true,"medications":[
                       {"id":"1","medicationName":"Paracétamol","dose":"1 g","frequency":"3/j","route":null},
                       {"id":"2","medicationName":"Aspirine"}],"generalInstructions":"","justification":null}""");
            g5Document(m, "instructions", "Consignes de sortie validées", """
                    {"warningSigns":"Fièvre","followUpRequired":false,"aNewField":"gardé"}""");
            g5Document(m, "decision", "Décision médicale de sortie validée", """
                    {"dischargeId":900001,"status":"WAITING_DEPARTURE","progressPercentage":80,
                     "observations":"Patient stable","publishedToG4":false}""");
        })).discharge();

        assertThat(discharge.attachments()).isEmpty();
        assertThat(discharge.consultations().get(0).compteRendu().sections()).containsExactly(
                new Consultation.Section("Compte rendu médical validé", null, """
                        Validé par : INPE000000001
                        Validé le : 2026-12-09T11:00:00Z
                        Motif de consultation : Douleur thoracique
                        Conclusion clinique : Sortie autorisée"""),
                new Consultation.Section("Ordonnance de sortie", null, """
                        Ordonnance nécessaire : oui
                        Médicaments :
                          - Médicament : Paracétamol
                            Dose : 1 g
                            Fréquence : 3/j
                          - Médicament : Aspirine"""),
                new Consultation.Section("Consignes de sortie validées", null, """
                        Signes d'alerte : Fièvre
                        Suivi nécessaire : non
                        aNewField : gardé"""),
                new Consultation.Section("Décision médicale de sortie validée", null, "Observations : Patient stable"));
    }

    @Test
    void jsonThatCannotBeLaidOutIsKeptAsSent() {
        DischargeBundleMapper.Discharge discharge = reader.read(mutated(m -> {
            entries(m).remove(2);
            g5Document(m, "broken", "A", "{not json");
            g5Document(m, "list", "B", "[1,2]");
        })).discharge();

        assertThat(discharge.consultations().get(0).compteRendu().sections())
                .extracting(Consultation.Section::text).containsExactly("{not json", "[1,2]");
    }

    @Test
    void g5sDischargePrescriptionBecomesActivePrescriptionsAndStaysInTheReport() {
        Consultation stay = reader.read(mutated(m -> {
            // 00:30 the next day in Morocco.
            m.put("occurredAt", "2026-12-09T23:30:00Z");
            ordonnance(m, """
                    {"prescriptionRequired": true, "medications": [
                      {"id": "a", "medicationName": "Paracétamol", "medicationCode": "N02BE01", "dosage": "500 mg",
                       "pharmaceuticalForm": "comprimé", "dose": "1 g", "frequency": "3 par jour", "route": "orale",
                       "duration": "5 jours", "quantity": "15", "instructions": "Après le repas"},
                      {"id": "b", "medicationName": " ", "dose": "1"},
                      {"id": "c", "medicationName": "Sérum physiologique"}]}""");
        })).discharge().consultations().get(0);

        assertThat(stay.prescriptions()).containsExactly(
                new Consultation.Prescription("pres-g5-900001-01", "Paracétamol", null,
                        "Dosage : 500 mg ; Forme : comprimé ; Dose : 1 g ; Fréquence : 3 par jour ; Voie : orale ; "
                                + "Durée : 5 jours ; Quantité : 15 ; Instructions : Après le repas ; Code : N02BE01",
                        null, null, null, null, LocalDate.of(2026, 12, 10), null, "active", List.of()),
                // The id keeps the medicine's place in G5's list, past the one without a name.
                new Consultation.Prescription("pres-g5-900001-03", "Sérum physiologique", null, null, null, null,
                        null, null, LocalDate.of(2026, 12, 10), null, "active", List.of()));
        assertThat(stay.compteRendu().sections()).extracting(Consultation.Section::text)
                .anySatisfy(text -> assertThat(text).contains("Médicament : Paracétamol"));
    }

    @Test
    void onlyG5sPrescriptionDocumentGivesPrescriptions() {
        String medicines = "{\"prescriptionRequired\": %s, \"medications\": [{\"medicationName\": \"Paracétamol\"}]}";
        for (Consumer<ObjectNode> change : List.<Consumer<ObjectNode>>of(
                m -> ordonnance(m, medicines.formatted(false)),
                m -> ordonnance(m, "{not json"),
                m -> {
                    ordonnance(m, medicines.formatted(true));
                    identifier(m, "urn:g5:discharge-document", "900001:INSTRUCTIONS");
                },
                m -> {
                    ordonnance(m, medicines.formatted(true));
                    identifier(m, "urn:someone-else", "900001:PRESCRIPTION");
                })) {
            assertThat(reader.read(mutated(change)).discharge().consultations().get(0).prescriptions()).isNull();
        }
    }

    @Test
    void aDocumentGoesToTheEncounterItNames() {
        DischargeBundleMapper.Discharge discharge = reader.read(mutated(m -> {
            secondEncounter(m);
            resource(m, 2).putObject("context").putArray("encounter").addObject()
                    .put("reference", "Encounter/encounter-old");
        })).discharge();

        assertThat(discharge.consultations()).filteredOn(c -> c.compteRendu() != null)
                .extracting(Consultation::id).containsExactly("encounter-old");
    }

    @Test
    void resourcesAndFieldsWeDoNotReadAreIgnored() {
        TopicBMessageReader.Finalized message = reader.read(mutated(m -> {
            m.put("anotherField", true);
            entries(m).addObject().putObject("resource").put("resourceType", "MedicationRequest").put("id", "mr-1");
            entries(m).addObject().putObject("resource").put("resourceType", "SomethingNew");
            resource(m, 0).put("maritalStatus", "unknown to us");
        }));

        assertThat(message.discharge().consultations()).hasSize(1);
    }

    @Test
    void aStoredDocumentWithoutAFileIsServedWithoutAUrl() {
        var listed = new Consultation.AttachedDocument("courrier-01", "other", null, null, null, null, "Courrier");

        assertThat(new DocumentReferenceMapper().toFhir(listed, "pat-001", "cons-001").content().get(0)
                .attachment().url()).isNull();
    }

    @Test
    void anUnreadableMessageIsRejected() {
        for (String payload : new String[] {null, "", "  ", "{", "[]", "{\"bundle\":\"x\"}"}) {
            assertThatThrownBy(() -> reader.read(payload)).as("payload %s", payload)
                    .isInstanceOfSatisfying(TopicBRejected.class,
                            rejected -> assertThat(rejected.source()).isNull());
        }
    }

    static Stream<Arguments> unusableMessages() {
        return Stream.of(
                change("no eventId", m -> m.remove("eventId")),
                change("no bundle", m -> m.remove("bundle")),
                change("an empty bundle", m -> entries(m).removeAll()),
                change("no patient id", m -> resource(m, 0).remove("id")),
                change("a patient id that is not a FHIR id", m -> resource(m, 0).put("id", "../x")),
                change("no INS", m -> resource(m, 0).remove("identifier")),
                change("two patients", m -> entries(m).add(entries(m).get(0).deepCopy())),
                change("a bad birth date", m -> resource(m, 0).put("birthDate", "yesterday")),
                change("no encounter id", m -> resource(m, 1).remove("id")),
                change("no status", m -> resource(m, 1).remove("status")),
                change("no class", m -> resource(m, 1).remove("class")),
                change("another patient's encounter",
                        m -> resource(m, 1).putObject("subject").put("reference", "Patient/other")),
                change("the same encounter twice", m -> entries(m).add(entries(m).get(1).deepCopy())),
                change("data that is not base64", m -> ((ObjectNode) resource(m, 2).get("content").get(0)
                        .get("attachment")).put("data", "***")),
                change("a document that could belong to either encounter", TopicBMessageReaderTest::secondEncounter),
                change("a document with no encounter at all", m -> entries(m).remove(1)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("unusableMessages")
    void anUnusableMessageIsRejected(String description, Consumer<ObjectNode> change) {
        String payload = mutated(change);

        assertThatThrownBy(() -> reader.read(payload)).isInstanceOf(TopicBRejected.class);
    }

    private static Arguments change(String description, Consumer<ObjectNode> change) {
        return Arguments.of(description, change);
    }

    private static ArrayNode entries(ObjectNode message) {
        return (ArrayNode) message.get("bundle").get("entry");
    }

    private static ObjectNode resource(ObjectNode message, int entry) {
        return (ObjectNode) entries(message).get(entry).get("resource");
    }

    private static void secondEncounter(ObjectNode message) {
        ObjectNode second = entries(message).get(1).deepCopy();
        ((ObjectNode) second.get("resource")).put("id", "encounter-old");
        entries(message).add(second);
    }

    /** Adds a DocumentReference shaped like the ones G5's publisher writes. */
    private static void g5Document(ObjectNode message, String id, String title, String content) {
        document(message, id, "application/json", content).put("title", title);
        ObjectNode added = resource(message, entries(message).size() - 1);
        added.putObject("type").put("text", title);
        added.putObject("context").putArray("encounter").addObject().put("reference", "Encounter/encounter-demo-01");
    }

    private static void ordonnance(ObjectNode message, String content) {
        g5Document(message, "g5-ordonnance", "Ordonnance de sortie", content);
        identifier(message, "urn:g5:discharge-document", "900001:PRESCRIPTION");
    }

    /** G5 sends one object, not FHIR's list. */
    private static void identifier(ObjectNode message, String system, String value) {
        resource(message, entries(message).size() - 1).putObject("identifier").put("system", system)
                .put("value", value);
    }

    /** Adds a DocumentReference and returns its attachment. */
    private static ObjectNode document(ObjectNode message, String id, String contentType, String content) {
        ObjectNode document = entries(message).addObject().putObject("resource")
                .put("resourceType", "DocumentReference").put("id", id).put("status", "current");
        return document.putArray("content").addObject().putObject("attachment").put("contentType", contentType)
                .put("data", java.util.Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
    }
}
