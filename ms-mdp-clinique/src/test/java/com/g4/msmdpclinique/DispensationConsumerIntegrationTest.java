package com.g4.msmdpclinique;

import com.g4.msmdpclinique.entity.AuditEvent;
import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.entity.Patient;
import com.g4.msmdpclinique.repository.AuditEventRepository;
import com.g4.msmdpclinique.repository.ConsultationRepository;
import com.g4.msmdpclinique.repository.PatientRepository;
import com.g4.msmdpclinique.service.DispensationService;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.index.IndexInfo;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

/**
 * The Topic C consumer, from a message on an embedded Kafka broker to the stored dispensation, its audit event
 * and the dead-letter topic, against a real MongoDB.
 */
@SpringBootTest(properties = {
        "mdp.minio.access-key=test",
        "mdp.minio.secret-key=test",
        "eureka.client.enabled=false",
        "spring.kafka.listener.auto-startup=true",
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
@EmbeddedKafka(partitions = 1, topics = {
        DispensationConsumerIntegrationTest.TOPIC, DispensationConsumerIntegrationTest.DEAD_LETTERS,
        DispensationConsumerIntegrationTest.PUBLIC_TOPIC, DispensationConsumerIntegrationTest.PUBLIC_DEAD_LETTERS,
        DispensationConsumerIntegrationTest.TOPIC_A})
class DispensationConsumerIntegrationTest extends AbstractMongoIntegrationTest {

    static final String TOPIC = "g2.dispensation.private.completed";
    static final String DEAD_LETTERS = "g2.dispensation.private.completed.dlq";
    static final String PUBLIC_TOPIC = "g4.dispensation.public.completed";
    static final String PUBLIC_DEAD_LETTERS = "g4.dispensation.public.completed.dlq";
    static final String TOPIC_A = "g4.dossier.research-consented";
    private static final Instant START = Instant.parse("2026-12-05T09:00:00Z");
    private static final Duration PATIENCE = Duration.ofSeconds(30);

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired EmbeddedKafkaBroker broker;
    @Autowired MongoOperations mongo;
    @Autowired ConsultationRepository consultations;
    @Autowired PatientRepository patients;
    @Autowired AuditEventRepository audits;
    @MockitoSpyBean DispensationService service;

    @BeforeEach
    void reset() {
        consultations.deleteAll();
        patients.deleteAll();
        audits.deleteAll();
        mongo.remove(new Query(), "counters");
        patients.insert(patient(false));
        consultations.insert(consultation("cons-001", prescription("pres-108", List.of())));
    }

    // --- success -------------------------------------------------------------------------------------------

    @Test
    void aDispensationIsWrittenIntoItsPrescriptionAndAudited() {
        send("k1", message("g2-0001", "pres-108"));

        awaitAudits(1);
        Consultation.Dispensation stored = onlyDispensation("cons-001", "pres-108");
        assertThat(stored).isEqualTo(new Consultation.Dispensation("disp-pres108-01", "g2-0001",
                new Consultation.Pharmacien("INPE000000321", null), new Consultation.Pharmacie("PHARM-RAB-012", null),
                Instant.parse("2026-12-06T09:30:00Z"), 30.0, "Amlodipine 5 mg", "C08CA01", 30, "completed"));

        // Stored as the read side expects it: "id" and "atc_code", and no type hint.
        Document raw = mongo.findById("cons-001", Document.class, "consultations");
        Document dispensation = raw.getList("prescriptions", Document.class).get(0)
                .getList("dispensations", Document.class).get(0);
        assertThat(dispensation.getString("id")).isEqualTo("disp-pres108-01");
        assertThat(dispensation.getString("atc_code")).isEqualTo("C08CA01");
        assertThat(dispensation).doesNotContainKeys("_id", "_class");

        assertThat(audits.findAll()).singleElement().satisfies(event -> {
            assertThat(event.action()).isEqualTo("C");
            assertThat(event.outcome()).isEqualTo("0");
            assertThat(event.scope()).isEqualTo("dispensation.write");
            assertThat(event.reason()).isEqualTo("dispensation_recorded");
            assertThat(event.agent()).isEqualTo(new AuditEvent.Agent("system", "groupe-b.pharmacy-sentinel",
                    "INPE000000321", "PHARMACIEN", null, null));
            assertThat(event.entity()).isEqualTo(
                    new AuditEvent.EntityRef("MedicationDispense", "disp-pres108-01", "pat-001"));
        });
    }

    @Test
    void onlyTheDispensationsOfThePrescriptionMove() {
        consultations.save(consultation("cons-001", prescription("pres-107", List.of()),
                prescription("pres-108", List.of())));
        consultations.insert(consultation("cons-002", prescription("pres-200", List.of())));

        send("k1", message("g2-0001", "pres-108"));

        awaitAudits(1);
        assertThat(onlyDispensation("cons-001", "pres-108").identifier()).isEqualTo("g2-0001");
        Consultation untouched = consultations.findById("cons-001").orElseThrow();
        assertThat(untouched.prescriptions().get(0).dispensations()).isEmpty();
        assertThat(consultations.findById("cons-002").orElseThrow().prescriptions().get(0).dispensations()).isEmpty();
        // Nothing else on the consultation changed.
        assertThat(untouched.status()).isEqualTo("in-progress");
        assertThat(untouched.prescriptions().get(1).medicament()).isEqualTo("Amlodipine 5 mg");
        assertThat(untouched.prescriptions().get(1).status()).isEqualTo("active");
    }

    @Test
    void theIdFollowsTheHighestStoredOneAndAPrescriptionWithoutTheArrayGetsOne() {
        consultations.save(consultation("cons-001", prescription("pres-108", List.of(
                // Stored before the Topic C fields existed.
                new Consultation.Dispensation("disp-pres108-03", new Consultation.Pharmacien("INPE000000111", "X"),
                        new Consultation.Pharmacie("PHARM-OLD", null), START, 1.0, 5, "completed")))));
        consultations.insert(consultation("cons-002", prescriptionWithoutDispensations("pres-200")));

        send("k1", message("g2-0001", "pres-108"));
        send("k2", message("g2-0002", "pres-200"));

        awaitAudits(2);
        assertThat(consultations.findById("cons-001").orElseThrow().prescriptions().get(0).dispensations())
                .extracting(Consultation.Dispensation::id).containsExactly("disp-pres108-03", "disp-pres108-04");
        assertThat(onlyDispensation("cons-002", "pres-200").id()).isEqualTo("disp-pres200-01");
    }

    // --- the public sector's topic -------------------------------------------------------------------------

    @Test
    void aPublicPharmacysDispensationIsRecordedToo() {
        kafka.send(PUBLIC_TOPIC, "k1", message("g2-0001", "pres-108")).join();

        awaitAudits(1);
        assertThat(onlyDispensation("cons-001", "pres-108").identifier()).isEqualTo("g2-0001");
    }

    @Test
    void aRejectedPublicMessageGoesToThePublicDeadLetterTopic() {
        String payload = message("g2-0001", "pres-999");
        kafka.send(PUBLIC_TOPIC, "unknown-public", payload).join();

        assertThat(deadLetter(PUBLIC_DEAD_LETTERS, "unknown-public").value()).isEqualTo(payload);
        awaitAudits(1);
        assertThat(storedDispensations()).isZero();
    }

    // --- replay --------------------------------------------------------------------------------------------

    @Test
    void aReplayedMessageWritesNothing() {
        send("k1", message("g2-0001", "pres-108"));
        send("k1", message("g2-0001", "pres-108"));
        // Same partition, so once this one is stored the replay has been dealt with.
        send("k1", message("g2-0002", "pres-108"));

        awaitAudits(2);
        assertThat(consultations.findById("cons-001").orElseThrow().prescriptions().get(0).dispensations())
                .extracting(Consultation.Dispensation::identifier, Consultation.Dispensation::id)
                .containsExactly(tuple("g2-0001", "disp-pres108-01"), tuple("g2-0002", "disp-pres108-02"));
        assertThat(audits.findAll()).hasSize(2).allSatisfy(event -> assertThat(event.outcome()).isEqualTo("0"));
    }

    @Test
    void theSameIdentifierSentToAnotherPrescriptionIsStillAReplay() {
        consultations.save(consultation("cons-001", prescription("pres-107", List.of()),
                prescription("pres-108", List.of())));

        send("k1", message("g2-0001", "pres-108"));
        send("k2", message("g2-0001", "pres-107"));
        send("k3", message("g2-0003", "pres-107"));

        awaitAudits(2);
        Consultation stored = consultations.findById("cons-001").orElseThrow();
        assertThat(stored.prescriptions().get(0).dispensations()).extracting(Consultation.Dispensation::identifier)
                .containsExactly("g2-0003");
        assertThat(stored.prescriptions().get(1).dispensations()).extracting(Consultation.Dispensation::identifier)
                .containsExactly("g2-0001");
    }

    // --- rejection -----------------------------------------------------------------------------------------

    @Test
    void anUnknownPrescriptionGoesToTheDeadLetterTopicAndIsAudited() {
        String payload = message("g2-0001", "pres-999");
        send("unknown", payload);

        ConsumerRecord<String, String> dead = deadLetter("unknown");
        assertThat(dead.value()).isEqualTo(payload);
        assertThat(new String(dead.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_TOPIC).value(),
                StandardCharsets.UTF_8)).isEqualTo(TOPIC);
        awaitAudits(1);
        assertThat(audits.findAll()).singleElement().satisfies(event -> {
            assertThat(event.action()).isEqualTo("C");
            assertThat(event.outcome()).isEqualTo("4");
            assertThat(event.reason()).isEqualTo("prescription_not_found");
            assertThat(event.scope()).isEqualTo("dispensation.write");
            assertThat(event.agent().identity()).isEqualTo("groupe-b.pharmacy-sentinel");
            assertThat(event.agent().type()).isEqualTo("system");
            assertThat(event.agent().role()).isEqualTo("PHARMACIEN");
            assertThat(event.agent().inpe()).isEqualTo("INPE000000321");
            assertThat(event.entity()).isEqualTo(new AuditEvent.EntityRef("MedicationDispense", null, null));
        });
        assertThat(storedDispensations()).isZero();
    }

    @Test
    void aMessageWithAMissingValueGoesToTheDeadLetterTopicAndIsAudited() {
        // Every kind of unusable message is told apart in DispensationEventMapperTest; this proves the routing once.
        String payload = message("g2-0001", "pres-108").replace("\"daysSupply\":{\"value\":30}", "\"daysSupply\":{}");
        send("incomplete", payload);

        assertThat(deadLetter("incomplete").value()).isEqualTo(payload);
        awaitAudits(1);
        assertThat(audits.findAll()).singleElement().satisfies(event -> {
            assertThat(event.outcome()).isEqualTo("4");
            assertThat(event.reason()).isEqualTo("invalid_event");
            assertThat(event.agent().identity()).isEqualTo("groupe-b.pharmacy-sentinel");
            assertThat(event.entity()).isEqualTo(new AuditEvent.EntityRef("MedicationDispense", null, null));
        });
        assertThat(storedDispensations()).isZero();
    }

    @Test
    void aRejectedMessageDoesNotBlockTheNextOne() {
        send("k1", "{");
        send("k2", message("g2-0001", "pres-108"));

        awaitAudits(2);
        assertThat(onlyDispensation("cons-001", "pres-108").identifier()).isEqualTo("g2-0001");
    }

    // --- transient failure ---------------------------------------------------------------------------------

    @Test
    void aTransientFailureIsRetriedNotDeadLettered() {
        doThrow(new IllegalStateException("MongoDB is away")).doCallRealMethod()
                .when(service).record(any());

        send("flaky", message("g2-0001", "pres-108"));

        awaitAudits(1);
        assertThat(onlyDispensation("cons-001", "pres-108").identifier()).isEqualTo("g2-0001");
        assertThat(audits.findAll()).singleElement().satisfies(event -> assertThat(event.outcome()).isEqualTo("0"));
        assertThat(deadLettersWithKey("flaky")).isEmpty();
    }

    // --- storage guarantees --------------------------------------------------------------------------------

    @Test
    void simultaneousMessagesNeverShareAnIdNorStoreOneIdentifierTwice() throws Exception {
        int writers = 6;
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        try {
            // Six different dispensations at once, plus the same one six times.
            List<Callable<Void>> work = new ArrayList<>();
            for (int i = 1; i <= writers; i++) {
                String payload = message("distinct-" + i, "pres-108");
                work.add(() -> {
                    service.record(payload);
                    return null;
                });
                String same = message("same", "pres-108");
                work.add(() -> {
                    service.record(same);
                    return null;
                });
            }
            for (Future<Void> done : pool.invokeAll(work)) {
                done.get();
            }
        } finally {
            pool.shutdown();
        }

        List<Consultation.Dispensation> stored = consultations.findById("cons-001").orElseThrow()
                .prescriptions().get(0).dispensations();
        assertThat(stored).extracting(Consultation.Dispensation::id).doesNotHaveDuplicates().hasSize(writers + 1);
        assertThat(stored).extracting(Consultation.Dispensation::identifier).doesNotHaveDuplicates()
                .contains("same", "distinct-1", "distinct-6");
        assertThat(audits.count()).isEqualTo(writers + 1);
    }

    @Test
    void theIdentifierIndexIsUniqueButOnlyForStoredIdentifiers() {
        List<IndexInfo> indexes = mongo.indexOps(Consultation.class).getIndexInfo();
        assertThat(indexes).filteredOn(index -> index.getName().startsWith("prescriptions.id")).hasSize(1);
        assertThat(indexes).filteredOn(index -> index.getName().startsWith("prescriptions.dispensations.identifier"))
                .singleElement().satisfies(index -> {
                    assertThat(index.isUnique()).isTrue();
                    assertThat(index.getPartialFilterExpression()).isNotNull();
                });

        // Many consultations without any identifier are fine, a second copy of a stored one is not.
        consultations.insert(consultation("cons-010", prescription("pres-010", List.of())));
        consultations.insert(consultation("cons-011", prescription("pres-011", List.of(legacyDispensation()))));
        consultations.insert(consultation("cons-012", prescription("pres-012", List.of(legacyDispensation()))));
        consultations.insert(consultation("cons-020", prescription("pres-020", List.of(withIdentifier("dup")))));
        assertThatThrownBy(() -> consultations.insert(
                consultation("cons-021", prescription("pres-021", List.of(withIdentifier("dup"))))))
                .isInstanceOf(DuplicateKeyException.class);
    }

    // --- helpers -------------------------------------------------------------------------------------------

    private void send(String key, String payload) {
        kafka.send(TOPIC, key, payload).join();
    }

    private void awaitAudits(int expected) {
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(audits.count()).isEqualTo(expected));
    }

    private Consultation.Dispensation onlyDispensation(String consultationId, String prescriptionId) {
        return consultations.findById(consultationId).orElseThrow().prescriptions().stream()
                .filter(prescription -> prescriptionId.equals(prescription.id()))
                .findFirst().orElseThrow().dispensations().stream()
                .reduce((first, second) -> {
                    throw new AssertionError("more than one dispensation on " + prescriptionId);
                }).orElseThrow();
    }

    private long storedDispensations() {
        return consultations.findAll().stream()
                .flatMap(consultation -> consultation.prescriptions().stream())
                .filter(prescription -> prescription.dispensations() != null)
                .mapToLong(prescription -> prescription.dispensations().size()).sum();
    }

    private ConsumerRecord<String, String> deadLetter(String key) {
        return deadLetter(DEAD_LETTERS, key);
    }

    private ConsumerRecord<String, String> deadLetter(String topic, String key) {
        long deadline = System.nanoTime() + PATIENCE.toNanos();
        while (System.nanoTime() < deadline) {
            List<ConsumerRecord<String, String>> found = deadLettersWithKey(topic, key);
            if (!found.isEmpty()) {
                return found.get(0);
            }
        }
        throw new AssertionError("nothing on " + topic + " for key " + key);
    }

    private List<ConsumerRecord<String, String>> deadLettersWithKey(String key) {
        return deadLettersWithKey(DEAD_LETTERS, key);
    }

    /** Reads the whole dead-letter topic once, from the start, with a consumer of its own. */
    private List<ConsumerRecord<String, String>> deadLettersWithKey(String topic, String key) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString(),
                ConsumerConfig.GROUP_ID_CONFIG, "dlq-reader-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        List<ConsumerRecord<String, String>> matching = new ArrayList<>();
        try (Consumer<String, String> reader = new DefaultKafkaConsumerFactory<>(config,
                new StringDeserializer(), new StringDeserializer()).createConsumer()) {
            reader.subscribe(List.of(topic));
            for (int polls = 0; polls < 6; polls++) {
                reader.poll(Duration.ofMillis(500)).forEach(record -> {
                    if (key.equals(record.key())) {
                        matching.add(record);
                    }
                });
                if (!matching.isEmpty()) {
                    break;
                }
            }
        }
        return matching;
    }

    private static String message(String identifier, String prescriptionId) {
        return """
                {"resourceType":"MedicationDispense","status":"completed",
                 "identifier":[{"system":"urn:g2:dispensation","value":"%s"}],
                 "subject":{"reference":"Patient/pat-001"},
                 "authorizingPrescription":[{"reference":"MedicationRequest/%s"}],
                 "performer":[{"actor":{"reference":"Practitioner/INPE000000321"},
                               "onBehalfOf":{"reference":"Organization/PHARM-RAB-012"}}],
                 "whenHandedOver":"2026-12-06T10:30:00+01:00",
                 "quantity":{"value":30,"unit":"comprimé"},
                 "medicationCodeableConcept":{"coding":[{"system":"http://www.whocc.no/atc","code":"C08CA01"}],
                                              "text":"Amlodipine 5 mg"},
                 "daysSupply":{"value":30}}
                """.formatted(identifier, prescriptionId);
    }

    private static Patient patient(boolean consent) {
        return new Patient("pat-001", "INS-001", null, true, "Alaoui", "Salma", "female", LocalDate.of(1990, 1, 1),
                null, null, null, null, null, List.of(), List.of(),
                new Patient.ResearchConsent(consent, START, "pat-001"));
    }

    private static Consultation.Prescription prescription(String id, List<Consultation.Dispensation> dispensations) {
        return new Consultation.Prescription(id, "Amlodipine 5 mg", "C08CA01", "1 cp/j", 30.0, "comprimé", 30, null,
                LocalDate.of(2026, 12, 5), null, "active", dispensations);
    }

    private static Consultation.Prescription prescriptionWithoutDispensations(String id) {
        return prescription(id, null);
    }

    private static Consultation.Dispensation legacyDispensation() {
        return new Consultation.Dispensation("disp-" + UUID.randomUUID(),
                new Consultation.Pharmacien("INPE000000111", null), new Consultation.Pharmacie("PHARM-OLD", null),
                START, 1.0, 5, "completed");
    }

    private static Consultation.Dispensation withIdentifier(String identifier) {
        return new Consultation.Dispensation("disp-" + UUID.randomUUID(), identifier,
                new Consultation.Pharmacien("INPE000000111", null), new Consultation.Pharmacie("PHARM-OLD", null),
                START, 1.0, "Amlodipine 5 mg", "C08CA01", 5, "completed");
    }

    private static Consultation consultation(String id, Consultation.Prescription... prescriptions) {
        return new Consultation(id, "pat-001", "in-progress", "AMB", null, "Contrôle", START, null,
                new Consultation.Doctor("INPE000000042", "Benali", "Nadia", null),
                new Consultation.Organization("CHU-RAB-01", "CHU", "hospital"),
                List.of(), List.of(), List.of(), List.of(prescriptions), null, List.of());
    }
}
