package com.g4.msmdpclinique.fhir.mapper;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.web.BadRequestException;
import com.g4.msmdpclinique.web.dto.fhir.FhirEncounter;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.Instant;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EncounterMapperTest {

    private static final String VALID = """
            {"resourceType":"Encounter","id":"ignored","status":"arrived","class":{"code":"AMB"},
             "type":[{"text":"Consultation de médecine générale"}],
             "subject":{"reference":"Patient/pat-001"},
             "period":{"start":"2026-12-04T10:00:00+01:00"},
             "reasonCode":[{"text":"Contrôle"}],
             "serviceProvider":{"reference":"Organization/CHU-RAB-01"}}
            """;

    private final ObjectMapper json = new ObjectMapper();
    private final EncounterMapper mapper = new EncounterMapper();
    private final Consultation.Organization organization =
            new Consultation.Organization("CHU-RAB-01", "CHU", "hospital");

    private FhirEncounter encounter(Consumer<ObjectNode> change) throws Exception {
        ObjectNode node = (ObjectNode) json.readTree(VALID);
        change.accept(node);
        return json.treeToValue(node, FhirEncounter.class);
    }

    @Test
    void mapsTheFhirPayloadToTheInternalDocument() throws Exception {
        Consultation consultation = mapper.fromFhir(encounter(node -> { }), organization);

        assertThat(consultation.id()).as("a client id is never reused").isNull();
        assertThat(consultation.patientId()).isEqualTo("pat-001");
        assertThat(consultation.status()).isEqualTo("arrived");
        assertThat(consultation.encounterClass()).isEqualTo("AMB");
        assertThat(consultation.type()).isEqualTo("Consultation de médecine générale");
        assertThat(consultation.motif()).isEqualTo("Contrôle");
        assertThat(consultation.startDate()).isEqualTo(Instant.parse("2026-12-04T09:00:00Z"));
        assertThat(consultation.endDate()).isNull();
        assertThat(consultation.doctor()).isNull();
        assertThat(consultation.organization()).isEqualTo(organization);
        assertThat(consultation.observations()).isEmpty();
        assertThat(consultation.prescriptions()).isEmpty();
    }

    @Test
    void rejectsInvalidPayloads() throws Exception {
        rejected(node -> node.put("resourceType", "Patient"), "resourceType");
        rejected(node -> node.remove("status"), "status");
        rejected(node -> node.put("status", "finished"), "status");
        rejected(node -> node.remove("class"), "class.code");
        rejected(node -> node.remove("subject"), "subject.reference");
        rejected(node -> node.putObject("subject").put("reference", "pat-001"), "subject.reference");
        rejected(node -> node.remove("period"), "period.start");
        rejected(node -> node.putObject("period").put("start", "2026-12-04"), "period.start");
        rejected(node -> node.putObject("period")
                .put("start", "2026-12-04T10:00:00+01:00")
                .put("end", "2026-12-04T09:00:00+01:00"), "period.end");
        rejected(node -> node.putArray("participant").addObject(), "participant");
    }

    @Test
    void requiresAWellFormedOrganizationReference() throws Exception {
        FhirEncounter missing = encounter(node -> node.remove("serviceProvider"));

        assertThatThrownBy(() -> mapper.organizationId(missing)).isInstanceOf(BadRequestException.class);
        assertThat(mapper.organizationId(encounter(node -> { }))).isEqualTo("CHU-RAB-01");
    }

    private void rejected(Consumer<ObjectNode> change, String field) throws Exception {
        FhirEncounter invalid = encounter(change);
        assertThatThrownBy(() -> mapper.fromFhir(invalid, organization))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining(field);
    }

    @Test
    void mapsSalmaSeedConsultationToFhirEncounter() throws Exception {
        ObjectMapper mapperWithTime = new ObjectMapper().registerModule(new JavaTimeModule());
        Consultation salmaConsultation;
        try (InputStream in = getClass().getResourceAsStream("/seed/salma-consultation.json")) {
            assertThat(in).isNotNull();
            salmaConsultation = mapperWithTime.readValue(in, Consultation.class);
        }

        FhirEncounter fhir = mapper.toFhir(salmaConsultation);

        assertThat(fhir.resourceType()).isEqualTo("Encounter");
        assertThat(fhir.id()).isEqualTo("cons-042");
        assertThat(fhir.status()).isEqualTo("finished");
        assertThat(fhir.encounterClass().code()).isEqualTo("AMB");
        assertThat(fhir.subject().reference()).isEqualTo("Patient/pat-001");
        assertThat(fhir.serviceProvider().reference()).isEqualTo("Organization/CHU-RAB-01");
        assertThat(fhir.participant()).hasSize(1);
        assertThat(fhir.participant().get(0).individual().reference()).isEqualTo("Practitioner/INPE-000001");
        assertThat(fhir.participant().get(0).individual().identifier())
                .isEqualTo(new FhirEncounter.Identifier("urn:ma:inpe", "INPE-000001"));
        assertThat(fhir.period().start()).isEqualTo("2026-11-20T08:00:00Z");
        assertThat(fhir.period().end()).isEqualTo("2026-11-20T08:25:00Z");
        assertThat(fhir.reasonCode().get(0).text()).isEqualTo("Contrôle de la tension artérielle");
    }
}
