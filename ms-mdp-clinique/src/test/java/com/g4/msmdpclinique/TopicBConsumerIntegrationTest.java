package com.g4.msmdpclinique;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.g4.msmdpclinique.entity.AuditEvent;
import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.entity.Patient;
import com.g4.msmdpclinique.integration.kafka.TopicAProducer;
import com.g4.msmdpclinique.integration.minio.MinioStorageService;
import com.g4.msmdpclinique.repository.AuditEventRepository;
import com.g4.msmdpclinique.repository.ConsultationRepository;
import com.g4.msmdpclinique.repository.PatientRepository;
import com.g4.msmdpclinique.service.ProcessedEventStore;
import com.g4.msmdpclinique.service.TopicBIngestionService;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The Topic B consumer, from G5's sample on an embedded Kafka broker to the stored dossier, its audit event, the
 * dead-letter topic and the Topic A publication, against a real MongoDB. MinIO is mocked.
 *
 * <p>All messages are on one partition and so handled in order: "nothing was written" is shown by a later message
 * that is.
 */
@SpringBootTest(properties = {
        "mdp.minio.access-key=test",
        "mdp.minio.secret-key=test",
        "eureka.client.enabled=false",
        "spring.kafka.listener.auto-startup=true",
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@EmbeddedKafka(partitions = 1, topics = {
        TopicBConsumerIntegrationTest.TOPIC, TopicBConsumerIntegrationTest.DEAD_LETTERS,
        TopicBConsumerIntegrationTest.TOPIC_A,
        "g2.dispensation.private.completed", "g4.dispensation.public.completed"})
class TopicBConsumerIntegrationTest extends AbstractMongoIntegrationTest {

    static final String TOPIC = "g5.discharge.finalized";
    static final String DEAD_LETTERS = "g5.discharge.finalized.dlq";
    static final String TOPIC_A = "g4.dossier.research-consented";
    private static final String EVENT = "g5-discharge-900001-finalized-v1";
    private static final String INS = "INS-FICTIF-001";
    private static final String ENCOUNTER = "encounter-demo-01";
    private static final Instant START = Instant.parse("2026-12-05T09:00:00Z");
    private static final Duration PATIENCE = Duration.ofSeconds(30);

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired EmbeddedKafkaBroker broker;
    @Autowired MongoOperations mongo;
    @Autowired ObjectMapper json;
    @Autowired ConsultationRepository consultations;
    @Autowired PatientRepository patients;
    @Autowired AuditEventRepository audits;
    @MockitoBean MinioStorageService storage;
    @MockitoSpyBean TopicBIngestionService service;
    @MockitoSpyBean TopicAProducer topicA;
    @MockitoSpyBean ProcessedEventStore processed;

    @BeforeEach
    void reset() {
        consultations.deleteAll();
        patients.deleteAll();
        audits.deleteAll();
        mongo.remove(new Query(), "counters");
        mongo.remove(new Query(), "topic_b_events");
    }

    // --- a new dossier -------------------------------------------------------------------------------------

    @Test
    void g5sSampleCreatesTheDossierAndAuditsIt() {
        String key = key();
        send(key, discharge(m -> m.put("eventId", key)));

        awaitApplied(key);

        Patient patient = patients.findById("patient-demo-01").orElseThrow();
        assertThat(patient.ins()).isEqualTo(INS);
        assertThat(patient.active()).isTrue();
        assertThat(patient.allergies()).isEmpty();
        assertThat(patient.insurance()).isNull();
        assertThat(patient.researchConsent().granted()).isFalse();

        Consultation stored = consultations.findById(ENCOUNTER).orElseThrow();
        assertThat(stored.patientId()).isEqualTo("patient-demo-01");
        assertThat(stored.status()).isEqualTo("finished");
        assertThat(stored.encounterClass()).isEqualTo("IMP");
        assertThat(stored.prescriptions()).isEmpty();
        assertThat(stored.attachedDocuments()).isEmpty();
        assertThat(stored.compteRendu().sections()).extracting(Consultation.Section::text)
                .containsExactly("Document fictif");

        Document raw = mongo.findById(ENCOUNTER, Document.class, "consultations");
        assertThat(raw).containsKeys("patient_id", "class", "compte_rendu", "attached_documents");
        assertThat(raw.get("compte_rendu", Document.class)).doesNotContainKey("_class");

        assertThat(audits.findAll()).singleElement().satisfies(event -> {
            assertThat(event.action()).isEqualTo("C");
            assertThat(event.outcome()).isEqualTo("0");
            assertThat(event.scope()).isEqualTo("dossier.sync");
            assertThat(event.reason()).isEqualTo("dossier_ingested");
            assertThat(event.agent())
                    .isEqualTo(new AuditEvent.Agent("system", "groupe-e.unknown", null, null, null, null));
            assertThat(event.entity())
                    .isEqualTo(new AuditEvent.EntityRef("Patient", "patient-demo-01", "patient-demo-01"));
        });
        verify(topicA, after(500).never()).send(any(), any());
    }

    // --- an existing dossier -------------------------------------------------------------------------------

    @Test
    void anExistingDossierIsFoundByItsInsAndKeepsWhatTheBundleDoesNotCarry() {
        Consultation.Dispensation dispensed = dispensation();
        patients.insert(patient("pat-001", INS, true));
        consultations.insert(consultation(ENCOUNTER, "pat-001",
                prescription("pres-107", List.of()), prescription("pres-108", List.of(dispensed))));
        mongo.updateFirst(Query.query(where("_id").is(ENCOUNTER)),
                new Update().set("compte_rendu_history", List.of(new Document("title", "version 1"))),
                "consultations");

        send(key(), discharge(m -> { }));

        awaitAudits(1);
        // The Bundle's own patient id is not ours: the INS decides.
        assertThat(patients.findById("patient-demo-01")).isEmpty();
        assertThat(patients.findById("pat-001").orElseThrow()).isEqualTo(patient("pat-001", INS, true));

        Consultation stored = consultations.findById(ENCOUNTER).orElseThrow();
        assertThat(stored.patientId()).isEqualTo("pat-001");
        // The Bundle says finished: a stay we hold keeps the status our doctor gave it.
        assertThat(stored.status()).isEqualTo("in-progress");
        assertThat(stored.encounterClass()).isEqualTo("IMP");
        assertThat(stored.startDate()).isEqualTo(START);
        assertThat(stored.motif()).isEqualTo("Contrôle");
        assertThat(stored.doctor().inpe()).isEqualTo("INPE000000042");
        assertThat(stored.organization().id()).isEqualTo("CHU-RAB-01");
        assertThat(stored.prescriptions()).extracting(Consultation.Prescription::id)
                .containsExactly("pres-107", "pres-108");
        assertThat(stored.prescriptions().get(1).dispensations()).containsExactly(dispensed);
        assertThat(stored.compteRendu().title()).isEqualTo("Compte rendu médical validé");
        assertThat(mongo.findById(ENCOUNTER, Document.class, "consultations")
                .getList("compte_rendu_history", Document.class)).hasSize(1);

        assertThat(audits.findAll()).singleElement()
                .satisfies(event -> assertThat(event.action()).isEqualTo("U"));
        verify(topicA, timeout(PATIENCE.toMillis())).send(eq(INS), anyString());
    }

    // --- a copy taken earlier ------------------------------------------------------------------------------

    /** G5 copies our dossier at medical validation and sends it after the patient left: ours may be newer. */
    @Test
    void aStaleCopyDoesNotUndoWhatChangedSinceValidation() {
        Instant end = START.plus(Duration.ofDays(2));
        Patient ours = new Patient("pat-001", INS, "AB123456", true, "Alaoui", "Salma", "F",
                LocalDate.of(1990, 1, 1), "12 rue Neuve", "Rabat", "+212600000002", "new@example.ma",
                null, List.of(), List.of(), new Patient.ResearchConsent(false, START, "patient"));
        patients.insert(ours);
        consultations.insert(new Consultation(ENCOUNTER, "pat-001", "finished", "IMP", "Hospitalisation",
                "Douleur thoracique", START, end, null, null, List.of(), List.of(), List.of(), List.of(), null,
                List.of()));

        send(key(), discharge(m -> {
            resource(m, 0).put("gender", "male").put("birthDate", "1980-05-05").put("active", false);
            demographics(resource(m, 0), "Ancien", "Nom", "1 rue Vieille", "Fès", "+212600000001",
                    "old@example.ma", "ZZ000000");
            visit(resource(m, 1), "in-progress", "AMB", "Consultation", "Ancien motif",
                    "2026-12-01T09:00:00Z", "2026-12-01T10:00:00Z");
        }));

        awaitAudits(1);
        assertThat(patients.findById("pat-001").orElseThrow()).isEqualTo(ours);
        Consultation stored = consultations.findById(ENCOUNTER).orElseThrow();
        assertThat(stored.status()).isEqualTo("finished");
        assertThat(stored.encounterClass()).isEqualTo("IMP");
        assertThat(stored.type()).isEqualTo("Hospitalisation");
        assertThat(stored.motif()).isEqualTo("Douleur thoracique");
        assertThat(stored.startDate()).isEqualTo(START);
        assertThat(stored.endDate()).isEqualTo(end);
        assertThat(stored.compteRendu().sections()).extracting(Consultation.Section::text)
                .containsExactly("Document fictif");
    }

    @Test
    void onlyTheValuesWeDoNotHoldAreTakenFromTheBundle() {
        patients.insert(patient("pat-001", INS, false));
        consultations.insert(consultation(ENCOUNTER, "pat-001"));

        send(key(), discharge(m -> {
            demographics(resource(m, 0), "Ancien", "Nom", "1 rue Vieille", "Fès", "+212600000001",
                    "old@example.ma", "ZZ000000");
            visit(resource(m, 1), "finished", "AMB", "Consultation", "Ancien motif",
                    "2026-12-01T09:00:00Z", "2026-12-07T10:00:00Z");
        }));

        awaitAudits(1);
        Patient patient = patients.findById("pat-001").orElseThrow();
        assertThat(patient).extracting(Patient::nom, Patient::prenom).containsExactly("Alaoui", "Salma");
        assertThat(patient).extracting(Patient::cin, Patient::address, Patient::ville, Patient::phoneNumber,
                        Patient::email)
                .containsExactly("ZZ000000", "1 rue Vieille", "Fès", "+212600000001", "old@example.ma");
        Consultation stored = consultations.findById(ENCOUNTER).orElseThrow();
        assertThat(stored).extracting(Consultation::status, Consultation::encounterClass, Consultation::motif,
                Consultation::startDate).containsExactly("in-progress", "IMP", "Contrôle", START);
        assertThat(stored.type()).isEqualTo("Consultation");
        assertThat(stored.endDate()).isEqualTo(Instant.parse("2026-12-07T10:00:00Z"));
    }

    /** The event is applied a second time when it fails before its id is recorded: one history entry all the same. */
    @Test
    void theReportADischargeReplacesIsKeptInTheHistoryOnce() {
        var ours = new Consultation.CompteRendu("Compte rendu du médecin", "amended", null,
                List.of(new Consultation.Section("Conclusion", null, "Texte du médecin")), null, START, null);
        patients.insert(patient("pat-001", INS, false));
        consultations.insert(consultation(ENCOUNTER, "pat-001").withCompteRendu(ours));
        String key = key();
        doThrow(new IllegalStateException("MongoDB is away")).doCallRealMethod().when(processed).mark(key);

        // A finer time than MongoDB keeps, as G5's clock gives.
        send(key, discharge(m -> m.put("eventId", key).put("occurredAt", "2026-12-09T12:00:00.123456Z")));

        awaitApplied(key);
        verify(processed, times(2)).mark(key);
        assertThat(consultations.findById(ENCOUNTER).orElseThrow().compteRendu().sections())
                .extracting(Consultation.Section::text).containsExactly("Document fictif");
        Document raw = mongo.findById(ENCOUNTER, Document.class, "consultations");
        assertThat(raw.get("compte_rendu", Document.class)).doesNotContainKey("_class");
        assertThat(raw.getList("compte_rendu_history", Document.class)).singleElement()
                .satisfies(report -> assertThat(report.getString("title")).isEqualTo("Compte rendu du médecin"));
    }

    // --- the discharge prescription ------------------------------------------------------------------------

    /** A pharmacist can then dispense it, and what the stay already held stays as it was. */
    @Test
    void theDischargePrescriptionIsAddedToTheStayOnce() {
        Consultation.Dispensation dispensed = dispensation();
        patients.insert(patient("pat-001", INS, false));
        consultations.insert(consultation(ENCOUNTER, "pat-001",
                prescription("pres-107", List.of()), prescription("pres-108", List.of(dispensed))));
        String key = key();
        // Applied twice: the first time fails before the event is recorded.
        doThrow(new IllegalStateException("MongoDB is away")).doCallRealMethod().when(processed).mark(key);

        send(key, discharge(m -> {
            m.put("eventId", key);
            ordonnance(m);
        }));

        awaitApplied(key);
        Consultation stored = consultations.findById(ENCOUNTER).orElseThrow();
        assertThat(stored.prescriptions()).extracting(Consultation.Prescription::id, Consultation.Prescription::status)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("pres-107", "active"),
                        org.assertj.core.groups.Tuple.tuple("pres-108", "active"),
                        org.assertj.core.groups.Tuple.tuple("pres-g5-900001-01", "active"));
        assertThat(stored.prescriptions().get(1).dispensations()).containsExactly(dispensed);
        assertThat(stored.prescriptions().get(2).medicament()).isEqualTo("Paracétamol");
    }

    @Test
    void aStayTheDischargeCreatesGetsItsPrescriptions() {
        send(key(), discharge(TopicBConsumerIntegrationTest::ordonnance));

        awaitAudits(1);
        assertThat(consultations.findById(ENCOUNTER).orElseThrow().prescriptions())
                .extracting(Consultation.Prescription::id).containsExactly("pres-g5-900001-01");
    }

    /** No clinical content goes on a cancelled consultation (conventions.md §3). */
    @Test
    void aCancelledStayGetsNoPrescription() {
        patients.insert(patient("pat-001", INS, false));
        consultations.insert(new Consultation(ENCOUNTER, "pat-001", "cancelled", "IMP", null, null, START, null,
                null, null, List.of(), List.of(), List.of(), List.of(), null, List.of()));

        send(key(), discharge(TopicBConsumerIntegrationTest::ordonnance));

        awaitAudits(1);
        assertThat(consultations.findById(ENCOUNTER).orElseThrow().prescriptions()).isEmpty();
    }

    // --- documents -----------------------------------------------------------------------------------------

    @Test
    void aFileSentAgainIsStoredUnderTheSameKeyAndListedOnce() {
        String stored = "patient-patient-demo-01/consult-encounter-demo-01/g5-ordonnance-01.pdf";
        String first = discharge(m -> {
            m.put("eventId", "event-1");
            file(m, "ordonnance-01", "application/pdf");
        });
        send(key(), first);
        send(key(), first.replace("event-1", "event-2"));

        awaitAudits(2);
        verify(storage, times(2)).store(eq(stored), any(), eq(8L), eq("application/pdf"));
        assertThat(consultations.findById(ENCOUNTER).orElseThrow().attachedDocuments()).singleElement()
                .satisfies(document -> {
                    assertThat(document.id()).isEqualTo("ordonnance-01");
                    assertThat(document.format()).isEqualTo("pdf");
                    assertThat(document.storageKey()).isEqualTo(stored);
                });
    }

    @Test
    void aFileS4AlreadyHoldsIsNotReplaced() {
        var own = new Consultation.AttachedDocument("doc-01", "lab_report", "pdf",
                "patient-pat-001/consult-encounter-demo-01/bilan.pdf", START, "INPE000000042", "Bilan");
        patients.insert(patient("pat-001", INS, false));
        consultations.insert(new Consultation(ENCOUNTER, "pat-001", "in-progress", "IMP", null, null, START, null,
                null, null, List.of(), List.of(), List.of(), List.of(), null, List.of(own)));

        send(key(), discharge(m -> {
            file(m, "doc-01", "application/pdf");
            file(m, "courrier-01", "application/msword");
        }));

        awaitAudits(1);
        assertThat(consultations.findById(ENCOUNTER).orElseThrow().attachedDocuments())
                .extracting(Consultation.AttachedDocument::id, Consultation.AttachedDocument::storageKey)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("doc-01", own.storageKey()),
                        org.assertj.core.groups.Tuple.tuple("courrier-01", null));
        verify(storage, never()).store(anyString(), any(), anyLong(), anyString());
    }

    // --- at-least-once -------------------------------------------------------------------------------------

    @Test
    void anEventAlreadyAppliedIsIgnored() {
        patients.insert(patient("pat-001", INS, true));
        String key = key();
        send(key, discharge(m -> m.put("eventId", key)));
        send(key, discharge(m -> {
            m.put("eventId", key);
            resource(m, 1).put("status", "cancelled");
        }));
        // The marker, so the replay above has been dealt with.
        send(key(), discharge(m -> m.put("eventId", "marker-" + key)));

        awaitAudits(2);
        assertThat(records(DEAD_LETTERS, key)).isEmpty();
        assertThat(consultations.findById(ENCOUNTER).orElseThrow().status()).isEqualTo("finished");
        verify(topicA, after(500).times(2)).send(eq(INS), anyString());
    }

    // --- rejection -----------------------------------------------------------------------------------------

    @Test
    void anUnusableMessageIsDeadLetteredAndAudited() {
        String key = key();
        String payload = discharge(m -> {
            m.put("eventId", key);
            resource(m, 0).remove("identifier");
        });
        send(key, payload);

        assertThat(deadLetter(key).value()).isEqualTo(payload);
        assertThat(audits.findAll()).singleElement().satisfies(event -> {
            assertThat(event.action()).isEqualTo("U");
            assertThat(event.outcome()).isEqualTo("4");
            assertThat(event.reason()).isEqualTo("invalid_event");
            assertThat(event.entity()).isEqualTo(new AuditEvent.EntityRef("Patient", null, null));
        });
        assertThat(patients.count()).isZero();
        assertThat(consultations.count()).isZero();
    }

    @Test
    void anUnreadableMessageIsDeadLetteredAndBlocksNothing() {
        String garbage = key();
        send(garbage, "{");
        send(key(), discharge(m -> { }));

        awaitAudits(2);
        deadLetter(garbage);
        assertThat(patients.findById("patient-demo-01")).isPresent();
    }

    @Test
    void anEncounterOfAnotherPatientRefusesTheWholeMessageBeforeAnyWrite() {
        patients.insert(patient("pat-002", "INS-002", false));
        consultations.insert(consultation(ENCOUNTER, "pat-002"));
        String key = key();
        send(key, discharge(m -> m.put("eventId", key)));

        deadLetter(key);
        assertThat(patients.findById("patient-demo-01")).isEmpty();
        assertThat(consultations.findById(ENCOUNTER).orElseThrow().patientId()).isEqualTo("pat-002");
        assertThat(audits.findAll()).singleElement().satisfies(event -> assertThat(event.entity())
                .isEqualTo(new AuditEvent.EntityRef("Patient", null, "patient-demo-01")));
    }

    @Test
    void aPatientIdHeldByAnotherInsRefusesTheMessage() {
        patients.insert(patient("patient-demo-01", "INS-002", false));
        String key = key();
        send(key, discharge(m -> m.put("eventId", key)));

        deadLetter(key);
        assertThat(patients.findById("patient-demo-01").orElseThrow().ins()).isEqualTo("INS-002");
        assertThat(consultations.count()).isZero();
    }

    // --- transient failure ---------------------------------------------------------------------------------

    @Test
    void aTransientFailureIsRetriedNotDeadLettered() {
        doThrow(new IllegalStateException("MongoDB is away")).doCallRealMethod().when(service).ingest(any());
        String key = key();

        send(key, discharge(m -> m.put("eventId", key)));

        awaitApplied(key);
        assertThat(patients.findById("patient-demo-01")).isPresent();
        assertThat(records(DEAD_LETTERS, key)).isEmpty();
    }

    @Test
    void aFailureThatLastsIsDeadLetteredOnce() {
        doThrow(new IllegalStateException("MongoDB is away")).when(service).ingest(any());
        String key = key();

        send(key, discharge(m -> m.put("eventId", key)));

        deadLetter(key);
        assertThat(records(DEAD_LETTERS, key)).hasSize(1);
    }

    // --- helpers -------------------------------------------------------------------------------------------

    private static String key() {
        return "k-" + UUID.randomUUID();
    }

    private void send(String key, String payload) {
        kafka.send(TOPIC, key, payload).join();
    }

    private void awaitAudits(int expected) {
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(audits.count()).isEqualTo(expected));
    }

    /** Waits until the event is recorded as applied: after its writes and its audit. */
    private void awaitApplied(String eventId) {
        await().atMost(PATIENCE).until(() -> processed.seen(eventId));
    }

    private ConsumerRecord<String, String> deadLetter(String key) {
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(records(DEAD_LETTERS, key)).isNotEmpty());
        return records(DEAD_LETTERS, key).get(0);
    }

    /** Reads a whole topic once, from the start, with a consumer of its own. */
    private List<ConsumerRecord<String, String>> records(String topic, String key) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString(),
                ConsumerConfig.GROUP_ID_CONFIG, "reader-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        List<ConsumerRecord<String, String>> matching = new ArrayList<>();
        try (org.apache.kafka.clients.consumer.Consumer<String, String> reader = new DefaultKafkaConsumerFactory<>(
                config, new StringDeserializer(), new StringDeserializer()).createConsumer()) {
            reader.subscribe(List.of(topic));
            // Two empty polls after the first records mean the end of this small topic.
            int idle = 0;
            for (int polls = 0; polls < 20 && idle < 3; polls++) {
                var batch = reader.poll(Duration.ofMillis(300));
                idle = batch.isEmpty() ? idle + 1 : 0;
                batch.forEach(record -> {
                    if (key.equals(record.key())) {
                        matching.add(record);
                    }
                });
            }
        }
        return matching;
    }

    /** G5's sample, changed by {@code change}. */
    private String discharge(Consumer<ObjectNode> change) {
        try (InputStream fixture = new ClassPathResource("topic-b/discharge-finalized.json").getInputStream()) {
            ObjectNode message = (ObjectNode) json.readTree(fixture);
            change.accept(message);
            return json.writeValueAsString(message);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ObjectNode resource(ObjectNode message, int entry) {
        JsonNode resource = message.get("bundle").get("entry").get(entry).get("resource");
        return (ObjectNode) resource;
    }

    private static void demographics(ObjectNode patient, String family, String given, String line, String city,
                                     String phone, String email, String cin) {
        ObjectNode name = patient.putArray("name").addObject().put("family", family);
        name.putArray("given").add(given);
        ObjectNode address = patient.putArray("address").addObject().put("city", city);
        address.putArray("line").add(line);
        ArrayNode telecom = patient.putArray("telecom");
        telecom.addObject().put("system", "phone").put("value", phone);
        telecom.addObject().put("system", "email").put("value", email);
        ((ArrayNode) patient.get("identifier")).addObject().put("system", "urn:ma:cin").put("value", cin);
    }

    private static void visit(ObjectNode encounter, String status, String encounterClass, String type, String reason,
                              String start, String end) {
        encounter.put("status", status);
        encounter.putObject("class").put("code", encounterClass);
        encounter.putArray("type").addObject().put("text", type);
        encounter.putArray("reasonCode").addObject().put("text", reason);
        encounter.putObject("period").put("start", start).put("end", end);
    }

    /** G5's discharge prescription, with one medicine. */
    private static void ordonnance(ObjectNode message) {
        ObjectNode document = ((ArrayNode) message.get("bundle").get("entry")).addObject().putObject("resource")
                .put("resourceType", "DocumentReference").put("id", "g5-ordonnance").put("status", "current");
        document.putObject("identifier").put("system", "urn:g5:discharge-document")
                .put("value", "900001:PRESCRIPTION");
        String content = "{\"prescriptionRequired\":true,\"medications\":[{\"medicationName\":\"Paracétamol\"}]}";
        document.putArray("content").addObject().putObject("attachment").put("contentType", "application/json")
                .put("data", Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
    }

    private static void file(ObjectNode message, String id, String contentType) {
        ObjectNode document = ((ArrayNode) message.get("bundle").get("entry")).addObject().putObject("resource")
                .put("resourceType", "DocumentReference").put("id", id).put("status", "current");
        document.putArray("content").addObject().putObject("attachment").put("contentType", contentType)
                .put("data", Base64.getEncoder().encodeToString("%PDF-1.4".getBytes(StandardCharsets.UTF_8)));
    }

    private static Patient patient(String id, String ins, boolean consent) {
        return new Patient(id, ins, null, true, "Alaoui", "Salma", "F", LocalDate.of(1990, 1, 1),
                null, null, null, null,
                new Patient.Insurance("CNSS", "CNSS-987654321", "actif", LocalDate.of(2015, 3, 1), null,
                        new Patient.Ald(true, "Hypertension artérielle", LocalDate.of(2024, 3, 1))),
                List.of(new Patient.Allergy("all-1", "Pénicilline", "allergy", "high", "active", null, null, null)),
                List.of(), new Patient.ResearchConsent(consent, START, "patient"));
    }

    private static Consultation.Prescription prescription(String id, List<Consultation.Dispensation> dispensations) {
        return new Consultation.Prescription(id, "Amlodipine 5 mg", "C08CA01", "1 par jour", 30.0,
                "comprimé", 30, null, LocalDate.of(2026, 12, 5), null, "active", dispensations);
    }

    private static Consultation.Dispensation dispensation() {
        return new Consultation.Dispensation("disp-pres108-01", "g2-0001",
                new Consultation.Pharmacien("INPE000000321", null), new Consultation.Pharmacie("PHARM-RAB-012", null),
                START, 30.0, "Amlodipine 5 mg", "C08CA01", 30, "completed");
    }

    private static Consultation consultation(String id, String patientId, Consultation.Prescription... prescriptions) {
        return new Consultation(id, patientId, "in-progress", "IMP", null, "Contrôle", START, null,
                new Consultation.Doctor("INPE000000042", "Benali", "Nadia", null),
                new Consultation.Organization("CHU-RAB-01", "CHU", "hospital"),
                List.of(), List.of(), List.of(), List.of(prescriptions), null, List.of());
    }
}
