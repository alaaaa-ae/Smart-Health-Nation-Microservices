package com.g4.msmdpclinique;

import com.g4.msmdpclinique.entity.AuditEvent;
import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.repository.AuditEventRepository;
import com.g4.msmdpclinique.repository.ConsultationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.net.URI;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** PATCH Encounter against a real MongoDB, behind the real security chain. */
@SpringBootTest(properties = {
        "mdp.minio.access-key=test",
        "mdp.minio.secret-key=test",
        "eureka.client.enabled=false"
})
@AutoConfigureMockMvc
class EncounterPatchIntegrationTest extends AbstractMongoIntegrationTest {

    private static final String BASE = "/fhir/v1/mdp/Encounter/";
    private static final String DOCTOR = "INPE000000042";
    private static final String OTHER_DOCTOR = "INPE000000099";
    private static final Instant START = Instant.parse("2026-12-05T09:00:00Z");

    private static final String ASSIGN = """
            {"resourceType":"Encounter","participant":[{"individual":
              {"reference":"Practitioner/INPE000000042","nom":"Benali","prenom":"Nadia","specialite":"Cardiologue"}}]}
            """;
    private static final String FINISH = """
            {"resourceType":"Encounter","status":"finished","period":{"end":"2026-12-05T11:00:00+01:00"}}
            """;

    @Autowired MockMvc mvc;
    @Autowired MongoOperations mongo;
    @Autowired ConsultationRepository consultations;
    @Autowired AuditEventRepository audits;

    @BeforeEach
    void reset() {
        consultations.deleteAll();
        audits.deleteAll();
        mongo.remove(new Query(), "counters");
        // cons-001 has no doctor yet. The others are the doctor's: open, finished and cancelled.
        consultations.insert(consultation("cons-001", "arrived", null));
        consultations.insert(consultation("cons-002", "in-progress", DOCTOR));
        consultations.insert(consultation("cons-003", "finished", DOCTOR));
        consultations.insert(consultation("cons-004", "cancelled", DOCTOR));
    }

    @Test
    void anIdentifierSentWithTheDoctorIsIgnored() throws Exception {
        // One that names another doctor, then one that is not even an Identifier.
        for (String sent : List.of("{\"system\":\"urn:ma:inpe\",\"value\":\"" + OTHER_DOCTOR + "\"}", "\"n'importe quoi\"")) {
            send("cons-001", reception(), ASSIGN.replace("\"nom\"", "\"identifier\":" + sent + ",\"nom\""))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.participant[0].individual.identifier.value").value(DOCTOR));
            assertThat(stored("cons-001").doctor().inpe()).isEqualTo(DOCTOR);
        }
    }

    @Test
    void receptionAssignsTheDoctorWhoCanThenFinishTheVisit() throws Exception {
        send("cons-001", reception(), ASSIGN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resourceType").value("Encounter"))
                .andExpect(jsonPath("$.status").value("arrived"))
                .andExpect(jsonPath("$.participant[0].individual.reference").value("Practitioner/" + DOCTOR))
                .andExpect(jsonPath("$.participant[0].individual.identifier.system").value("urn:ma:inpe"))
                .andExpect(jsonPath("$.participant[0].individual.identifier.value").value(DOCTOR))
                .andExpect(jsonPath("$.participant[0].individual.nom").value("Benali"));
        assertThat(stored("cons-001").doctor())
                .isEqualTo(new Consultation.Doctor(DOCTOR, "Benali", "Nadia", "Cardiologue"));

        send("cons-001", doctor(DOCTOR), FINISH)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("finished"))
                .andExpect(jsonPath("$.period.end").value("2026-12-05T10:00:00Z"));

        Consultation done = stored("cons-001");
        assertThat(done.status()).isEqualTo("finished");
        assertThat(done.endDate()).isEqualTo(Instant.parse("2026-12-05T10:00:00Z"));
        assertThat(done.doctor().inpe()).isEqualTo(DOCTOR);
        // Everything a PATCH does not name is left as it was.
        assertThat(done.patientId()).isEqualTo("pat-001");
        assertThat(done.startDate()).isEqualTo(START);
        assertThat(done.motif()).isEqualTo("Contrôle");
        assertThat(done.organization()).isEqualTo(organization());

        assertThat(audits.findAll())
                .extracting(AuditEvent::action, AuditEvent::outcome, AuditEvent::reason,
                        event -> event.agent().role(), event -> event.agent().identity())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("U", "0", "doctor_assigned", "RECEPTIONNISTE", "42"),
                        org.assertj.core.groups.Tuple.tuple("U", "0", "encounter_updated", "MEDECIN", "9"));
        assertThat(audits.findAll()).allSatisfy(event -> assertThat(event.entity())
                .isEqualTo(new AuditEvent.EntityRef("Consultation", "cons-001", "pat-001")));
    }

    @Test
    void receptionMayReassignWhileTheConsultationIsOpen() throws Exception {
        send("cons-002", reception(), ASSIGN.replace(DOCTOR, OTHER_DOCTOR)).andExpect(status().isOk());

        send("cons-002", doctor(DOCTOR), FINISH).andExpect(status().isForbidden());
        send("cons-002", doctor(OTHER_DOCTOR), FINISH).andExpect(status().isOk());
    }

    @Test
    void aDoctorCannotChangeAConsultationAssignedToSomeoneElseOrToNobody() throws Exception {
        send("cons-002", doctor(OTHER_DOCTOR), FINISH)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        send("cons-001", doctor(DOCTOR), FINISH).andExpect(status().isForbidden());
        // Nor learn whether a guessed value matches the stored one.
        send("cons-002", doctor(OTHER_DOCTOR),
                "{\"resourceType\":\"Encounter\",\"status\":\"arrived\",\"subject\":{\"reference\":\"Patient/x\"}}")
                .andExpect(status().isForbidden());
        // A MEDECIN token without an inpe claim is nobody's doctor.
        send("cons-002", jwt().jwt(token -> token.claim("uid", "9").claim("roles", List.of("MEDECIN"))), FINISH)
                .andExpect(status().isForbidden());

        assertThat(stored("cons-002").status()).isEqualTo("in-progress");
        assertThat(audits.findAll()).hasSize(4)
                .allSatisfy(event -> {
                    assertThat(event.outcome()).isEqualTo("4");
                    assertThat(event.reason()).isEqualTo("permission_denied");
                });
    }

    @Test
    void eachRoleIsLimitedToItsOwnKindOfChange() throws Exception {
        send("cons-002", reception(), FINISH).andExpect(status().isForbidden());
        send("cons-002", doctor(DOCTOR), ASSIGN).andExpect(status().isForbidden());

        assertThat(stored("cons-002")).isEqualTo(consultation("cons-002", "in-progress", DOCTOR));
        assertThat(audits.findAll()).extracting(AuditEvent::outcome).containsExactly("4", "4");
    }

    @Test
    void otherRolesAndMachinesAreStoppedByTheFilterAndAudited() throws Exception {
        send("cons-002", role("PHARMACIEN"), FINISH)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.path").value(BASE + "cons-002"));
        send("cons-002", jwt().jwt(token -> token.subject("g5-client").claim("scope", "stats.read")), FINISH)
                .andExpect(status().isForbidden());
        mvc.perform(patch(URI.create("/fhir/v1/mdp/%45ncounter/cons-002")).with(role("PATIENT"))
                        .contentType("application/fhir+json").content(FINISH))
                .andExpect(status().isForbidden());

        assertThat(stored("cons-002").status()).isEqualTo("in-progress");
        assertThat(audits.findAll()).hasSize(3).allSatisfy(event -> {
            assertThat(event.action()).isEqualTo("U");
            assertThat(event.outcome()).isEqualTo("4");
            assertThat(event.entity()).isEqualTo(new AuditEvent.EntityRef("Consultation", "cons-002", null));
        });
    }

    @Test
    void theDoctorCanCorrectTheEndOfAFinishedConsultation() throws Exception {
        send("cons-003", doctor(DOCTOR), endAt("2026-12-05T09:30:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("finished"))
                .andExpect(jsonPath("$.period.end").value("2026-12-05T09:30:00Z"));
        // Repeating the status is not a change of status.
        send("cons-003", doctor(DOCTOR), FINISH).andExpect(status().isOk());

        Consultation corrected = stored("cons-003");
        assertThat(corrected.status()).isEqualTo("finished");
        assertThat(corrected.endDate()).isEqualTo(Instant.parse("2026-12-05T10:00:00Z"));
        assertThat(corrected.doctor().inpe()).isEqualTo(DOCTOR);
        assertThat(audits.findAll()).extracting(AuditEvent::outcome, AuditEvent::reason)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("0", "encounter_updated"),
                        org.assertj.core.groups.Tuple.tuple("0", "encounter_updated"));
    }

    @Test
    void aFinishedConsultationIsNeitherReopenedNorReassigned() throws Exception {
        for (String status : List.of("planned", "arrived", "in-progress", "cancelled")) {
            send("cons-003", doctor(DOCTOR), "{\"resourceType\":\"Encounter\",\"status\":\"" + status
                    + "\",\"period\":{\"end\":\"2026-12-05T09:30:00Z\"}}")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("DATA_CONFLICT"));
        }
        send("cons-003", reception(), ASSIGN.replace(DOCTOR, OTHER_DOCTOR)).andExpect(status().isConflict());

        assertThat(stored("cons-003")).isEqualTo(consultation("cons-003", "finished", DOCTOR));
        assertThat(audits.findAll()).hasSize(5).extracting(AuditEvent::reason)
                .containsOnly("invalid_status_transition");
    }

    @Test
    void anEndCorrectionKeepsTheOtherRules() throws Exception {
        send("cons-003", doctor(OTHER_DOCTOR), endAt("2026-12-05T09:30:00Z")).andExpect(status().isForbidden());
        send("cons-003", reception(), endAt("2026-12-05T09:30:00Z")).andExpect(status().isForbidden());
        send("cons-003", doctor(DOCTOR), endAt("2026-12-05T08:00:00Z")).andExpect(status().isBadRequest());

        assertThat(stored("cons-003")).isEqualTo(consultation("cons-003", "finished", DOCTOR));
        assertThat(audits.findAll()).extracting(AuditEvent::reason)
                .containsExactly("permission_denied", "permission_denied");
    }

    @Test
    void aCancelledConsultationIsLocked() throws Exception {
        send("cons-004", doctor(DOCTOR), endAt("2026-12-05T09:30:00Z")).andExpect(status().isConflict());
        send("cons-004", doctor(DOCTOR), FINISH).andExpect(status().isConflict());
        send("cons-004", reception(), ASSIGN.replace(DOCTOR, OTHER_DOCTOR)).andExpect(status().isConflict());

        assertThat(stored("cons-004")).isEqualTo(consultation("cons-004", "cancelled", DOCTOR));
        assertThat(audits.findAll()).hasSize(3).extracting(AuditEvent::reason)
                .containsOnly("invalid_status_transition");
    }

    private static String endAt(String end) {
        return "{\"resourceType\":\"Encounter\",\"period\":{\"end\":\"" + end + "\"}}";
    }

    @Test
    void immutableFieldsCannotChangeButMayBeRepeated() throws Exception {
        for (String field : List.of(
                "\"id\":\"cons-001\"",
                "\"subject\":{\"reference\":\"Patient/pat-002\"}",
                "\"class\":{\"code\":\"EMER\"}",
                "\"type\":[{\"text\":\"Autre\"}]",
                "\"reasonCode\":[{\"text\":\"Autre\"}]",
                "\"serviceProvider\":{\"reference\":\"Organization/OTHER\"}",
                "\"period\":{\"start\":\"2026-12-01T09:00:00Z\",\"end\":\"2026-12-05T11:00:00Z\"}")) {
            send("cons-002", doctor(DOCTOR),
                    "{\"resourceType\":\"Encounter\",\"status\":\"arrived\"," + field + "}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
        }
        assertThat(stored("cons-002")).isEqualTo(consultation("cons-002", "in-progress", DOCTOR));
        assertThat(audits.findAll()).hasSize(7).extracting(AuditEvent::reason).containsOnly("forbidden_field");

        send("cons-002", doctor(DOCTOR), """
                {"resourceType":"Encounter","id":"cons-002","status":"arrived","class":{"code":"AMB"},
                 "subject":{"reference":"Patient/pat-001"},"reasonCode":[{"text":"Contrôle"}],
                 "serviceProvider":{"reference":"Organization/CHU-RAB-01"},
                 "period":{"start":"2026-12-05T10:00:00+01:00"}}
                """).andExpect(status().isOk());
    }

    @Test
    void invalidRequestsAreRejectedWithoutChangingAnything() throws Exception {
        String empty = "{\"resourceType\":\"Encounter\"}";
        String both = ASSIGN.replaceFirst("\\{", "{\"status\":\"arrived\",");
        for (String body : List.of(
                empty,
                both,
                "{\"status\":\"arrived\"}",
                "{\"resourceType\":\"Encounter\",\"status\":\"done\"}",
                "{\"resourceType\":\"Encounter\",\"status\":\"finished\"}",
                "{\"resourceType\":\"Encounter\",\"period\":{\"end\":\"2026-12-05T08:00:00Z\"}}",
                "{\"resourceType\":\"Encounter\",\"period\":{\"end\":\"demain\"}}",
                "{")) {
            send("cons-002", doctor(DOCTOR), body).andExpect(status().isBadRequest());
        }
        for (String body : List.of(
                "{\"resourceType\":\"Encounter\",\"participant\":[]}",
                "{\"resourceType\":\"Encounter\",\"participant\":[{}]}",
                ASSIGN.replace(DOCTOR, "INPE-000001"),
                ASSIGN.replace("\"nom\":\"Benali\",", ""),
                ASSIGN.replace("Nadia", " "))) {
            send("cons-001", reception(), body).andExpect(status().isBadRequest());
        }

        assertThat(stored("cons-001").doctor()).isNull();
        assertThat(stored("cons-002")).isEqualTo(consultation("cons-002", "in-progress", DOCTOR));
        assertThat(audits.count()).isZero();
    }

    @Test
    void unknownConsultationIs404AndAudited() throws Exception {
        send("cons-999", reception(), ASSIGN)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        assertThat(audits.findAll()).singleElement().satisfies(event -> {
            assertThat(event.reason()).isEqualTo("encounter_not_found");
            assertThat(event.entity()).isEqualTo(new AuditEvent.EntityRef("Consultation", "cons-999", null));
        });
    }

    @Test
    void noTokenIs401() throws Exception {
        mvc.perform(patch(BASE + "cons-002").contentType("application/fhir+json").content(FINISH))
                .andExpect(status().isUnauthorized());
        assertThat(audits.count()).isZero();
    }

    private ResultActions send(String id, JwtRequestPostProcessor caller, String body) throws Exception {
        return mvc.perform(patch(BASE + id).with(caller).contentType("application/fhir+json").content(body));
    }

    private Consultation stored(String id) {
        return consultations.findById(id).orElseThrow();
    }

    private static JwtRequestPostProcessor reception() {
        return role("RECEPTIONNISTE");
    }

    private static JwtRequestPostProcessor role(String role) {
        return jwt().jwt(token -> token.claim("uid", "42").claim("roles", List.of(role)));
    }

    private static JwtRequestPostProcessor doctor(String inpe) {
        return jwt().jwt(token -> token.claim("uid", "9").claim("roles", List.of("MEDECIN")).claim("inpe", inpe));
    }

    private static Consultation.Organization organization() {
        return new Consultation.Organization("CHU-RAB-01", "CHU", "hospital");
    }

    private static Consultation consultation(String id, String status, String inpe) {
        return new Consultation(id, "pat-001", status, "AMB", null, "Contrôle", START, null,
                inpe == null ? null : new Consultation.Doctor(inpe, "Benali", "Nadia", null), organization(),
                List.of(), List.of(), List.of(), List.of(), null, List.of());
    }
}
