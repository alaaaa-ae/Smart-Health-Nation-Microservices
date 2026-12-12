package ma.smarthealth.g5.discharge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import ma.smarthealth.g5.discharge.domain.*;
import ma.smarthealth.g5.discharge.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class FinalBundleIdentityTest {
    private final ObjectMapper mapper = new ObjectMapper();

    private FinalBundleOutbox createEvent(long id) {
        var workflows = mock(DischargeWorkflowRepository.class);
        var outbox = mock(FinalBundleOutboxRepository.class);
        var workflow = new DischargeWorkflow();
        workflow.setId(id);
        workflow.setFinalBundleJson("{\"resourceType\":\"Bundle\",\"type\":\"collection\"}");
        workflow.setDepartureConfirmedAt(Instant.parse("2026-12-01T12:00:00Z"));
        when(workflows.findByFinalBundleJsonIsNotNullOrderByIdAsc(any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(workflow)));
        when(workflows.findLockedById(id)).thenReturn(Optional.of(workflow));
        var service = new DischargeFinalBundleService(null, workflows, null, null, null,
                null, null, null, mapper, outbox, "g5.discharge.finalized", 86400000);
        service.backfillFinalizedBundleOutbox();
        var saved = org.mockito.ArgumentCaptor.forClass(FinalBundleOutbox.class);
        verify(outbox).save(saved.capture());
        // Existing rows, including legacy IDs, must never be rewritten by backfill.
        when(outbox.existsByDischargeId(id)).thenReturn(true);
        service.backfillFinalizedBundleOutbox();
        verify(outbox, times(1)).save(any());
        return saved.getValue();
    }

    @Test void uniqueAcrossDischargesAndDatabaseSequenceResets() throws Exception {
        var first = createEvent(1);
        var second = createEvent(2);
        var afterReset = createEvent(1);
        assertThat(Set.of(first.getEventId(), second.getEventId(), afterReset.getEventId())).hasSize(3);
        for (var row : List.of(first, second, afterReset)) {
            assertThat(UUID.fromString(row.getEventId()).version()).isEqualTo(4);
            assertThat(mapper.readTree(row.getPayloadJson()).path("eventId").asText()).isEqualTo(row.getEventId());
        }
    }

    @Test void bundleFinishesOnlyEncounterCopyAndPreservesUtf8ThroughKafkaSerialization() throws Exception {
        var source = mapper.readTree("""
            {"resourceType":"Bundle","type":"collection","entry":[
              {"resource":{"resourceType":"Patient","id":"p1","identifier":[{"value":"INS-TEST"}]}},
              {"fullUrl":"http://g4/Encounter/e1","resource":{"resourceType":"Encounter","id":"e1","status":"in-progress",
                "period":{"start":"2026-12-01T08:00:00Z"},
                "subject":{"reference":"Patient/p1"},"serviceProvider":{"reference":"Organization/CHU-RAB-01"}}}]}
            """);
        String title = "Compte rendu m\u00e9dical valid\u00e9";
        String content = "{\"note\":\"Contr\u00f4le r\u00e9alis\u00e9\"}";
        var document = new FinalDischargeBundleBuilder.ClinicalDocument("REPORT", title, content,
                "INPE000000002", Instant.parse("2026-12-01T12:00:00Z"), "2");
        String bundle = new FinalDischargeBundleBuilder(mapper).build(1, "INS-TEST", "e1", "CHU-RAB-01",
                Instant.parse("2026-12-01T12:00:00Z"), source, new ma.smarthealth.g5.discharge.client.g4.dto.G4PatientDto(
                        "INS-TEST", "p1", "Test", "Patient", null, null), List.of(document), "INPE000000002");
        try (var serializer = new org.apache.kafka.common.serialization.StringSerializer();
             var deserializer = new org.apache.kafka.common.serialization.StringDeserializer()) {
            var received = mapper.readTree(deserializer.deserialize("test", serializer.serialize("test", bundle)));
            var entries = received.path("entry");
            var encounter = entries.get(2).path("resource");
            assertThat(encounter.path("id").asText()).isEqualTo("e1");
            assertThat(encounter.path("status").asText()).isEqualTo("finished");
            assertThat(encounter.path("period").path("start").asText()).isEqualTo("2026-12-01T08:00:00Z");
            assertThat(encounter.path("period").path("end").asText()).isEqualTo("2026-12-01T12:00:00Z");
            assertThat(entries.get(2).path("fullUrl").asText()).isEqualTo("http://g4/Encounter/e1");
            assertThat(source.path("entry").get(1).path("resource").path("status").asText()).isEqualTo("in-progress");
            assertThat(source.path("entry").get(1).path("resource").path("period").has("end")).isFalse();
            assertThat(entries.get(1).path("resource")).isEqualTo(source.path("entry").get(0).path("resource"));
            var report = entries.get(3).path("resource");
            assertThat(report.path("type").path("text").asText()).isEqualTo(title);
            var attachment = report.path("content").get(0).path("attachment");
            assertThat(attachment.path("title").asText()).isEqualTo(title);
            assertThat(new String(Base64.getDecoder().decode(attachment.path("data").asText()),
                    java.nio.charset.StandardCharsets.UTF_8)).isEqualTo(content);
        }
    }

    private com.fasterxml.jackson.databind.JsonNode build(long dischargeId, String status, String start) throws Exception {
        var source = mapper.readTree("""
            {"resourceType":"Bundle","type":"collection","entry":[
              {"resource":{"resourceType":"Patient","id":"p1","identifier":[{"value":"INS-TEST"}]}},
              {"resource":{"resourceType":"Encounter","id":"e1","status":"in-progress",
                "subject":{"reference":"Patient/p1"},"serviceProvider":{"reference":"Organization/CHU-RAB-01"}}},
              {"resource":{"resourceType":"Encounter","id":"other","status":"in-progress"}}]}
            """);
        var encounter = (com.fasterxml.jackson.databind.node.ObjectNode) source.path("entry").get(1).path("resource");
        encounter.put("status", status);
        if (start != null) encounter.putObject("period").put("start", start);
        var document = new FinalDischargeBundleBuilder.ClinicalDocument("REPORT", "Report", "{}",
                "INPE000000002", Instant.parse("2026-12-01T12:00:00Z"), "2");
        return mapper.readTree(new FinalDischargeBundleBuilder(mapper).build(dischargeId, "INS-TEST", "e1", "CHU-RAB-01",
                Instant.parse("2026-12-01T12:00:00Z"), source,
                new ma.smarthealth.g5.discharge.client.g4.dto.G4PatientDto("INS-TEST", "p1", "Test", "Patient", null, null),
                List.of(document), "INPE000000002"));
    }

    @Test void newResourcesCannotCollideWhenSqlIdsAreReused() throws Exception {
        var first = build(1, "in-progress", null);
        for (var second : List.of(build(2, "in-progress", null), build(1, "in-progress", null))) {
            assertThat(second.path("id")).isNotEqualTo(first.path("id"));
            assertThat(second.path("identifier")).isNotEqualTo(first.path("identifier"));
            for (int index : List.of(0, 4)) {
                var a = first.path("entry").get(index);
                var b = second.path("entry").get(index);
                assertThat(b.path("fullUrl")).isNotEqualTo(a.path("fullUrl"));
                assertThat(b.path("resource").path("id")).isNotEqualTo(a.path("resource").path("id"));
                assertThat(b.path("resource").path("identifier")).isNotEqualTo(a.path("resource").path("identifier"));
            }
            var report = second.path("entry").get(4).path("resource");
            assertThat(report.path("subject").path("reference").asText()).isEqualTo("Patient/p1");
            assertThat(report.path("context").path("encounter").get(0).path("reference").asText()).isEqualTo("Encounter/e1");
            assertThat(second.path("entry").get(0).path("resource").path("section").toString())
                    .contains("DocumentReference/" + report.path("id").asText());
            assertThat(second.path("entry").get(3).path("resource").path("status").asText()).isEqualTo("in-progress");
            assertThat(second.path("entry").get(2).path("resource").path("period").path("end").asText())
                    .isEqualTo("2026-12-01T12:00:00Z");
        }
    }

    @Test void invalidDepartureOrCancelledEncounterCannotBePublished() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> build(1, "cancelled", null))
                .isInstanceOf(ma.smarthealth.g5.discharge.exception.ApiException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> build(1, "in-progress", "2026-12-02T00:00:00Z"))
                .isInstanceOf(ma.smarthealth.g5.discharge.exception.ApiException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> build(1, "in-progress", "not-a-date"))
                .isInstanceOf(ma.smarthealth.g5.discharge.exception.ApiException.class);
    }
}
