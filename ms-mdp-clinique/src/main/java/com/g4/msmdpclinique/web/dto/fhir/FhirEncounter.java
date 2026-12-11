package com.g4.msmdpclinique.web.dto.fhir;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** The subset of a FHIR R4 Encounter this service reads on write and emits on read. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record FhirEncounter(
        String resourceType,
        String id,
        String status,
        @JsonProperty("class") Coding encounterClass,
        List<CodeableConcept> type,
        Reference subject,
        List<Participant> participant,
        Period period,
        List<CodeableConcept> reasonCode,
        Reference serviceProvider) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Coding(String system, String code, String display) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CodeableConcept(String text) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Reference(String reference) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Period(String start, String end) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Participant(Individual individual) {
    }

    /**
     * {@code nom}, {@code prenom}, {@code specialite} are our additions to the FHIR Reference (conventions.md §5).
     * {@code identifier} is only emitted: what a caller sends there is not parsed, the doctor is the
     * {@code reference}.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(value = "identifier", allowGetters = true)
    public record Individual(String reference, Identifier identifier, String nom, String prenom, String specialite) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Identifier(String system, String value) {
    }

    /** The response to a create: what was stored (one type, one reason), under the assigned id. */
    public FhirEncounter asCreated(String assignedId) {
        return new FhirEncounter(resourceType, assignedId, status, encounterClass, first(type), subject, null,
                period, first(reasonCode), serviceProvider);
    }

    private static List<CodeableConcept> first(List<CodeableConcept> concepts) {
        return concepts == null || concepts.isEmpty() || concepts.get(0) == null ? null : List.of(concepts.get(0));
    }
}
