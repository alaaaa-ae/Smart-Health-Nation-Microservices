package com.g4.msmdpclinique.entity;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * DPI_Reference.md §2.2. Embedded {@code id} properties carry an explicit {@code @Field("id")},
 * otherwise Spring Data would store them as {@code _id}.
 */
@Document("consultations")
public record Consultation(
        @Id String id,
        @Field("patient_id") @JsonProperty("patient_id") String patientId,
        String status,
        @Field("class") @JsonProperty("class") String encounterClass,
        String type,
        String motif,
        Instant startDate,
        Instant endDate,
        Doctor doctor,
        Organization organization,
        List<Observation> observations,
        List<Diagnosis> diagnoses,
        List<Procedure> procedures,
        List<Prescription> prescriptions,
        @Field("compte_rendu") @JsonProperty("compte_rendu") CompteRendu compteRendu,
        @Field("attached_documents") @JsonProperty("attached_documents") List<AttachedDocument> attachedDocuments) {

    public Consultation withId(String newId) {
        return new Consultation(newId, patientId, status, encounterClass, type, motif, startDate, endDate, doctor,
                organization, observations, diagnoses, procedures, prescriptions, compteRendu, attachedDocuments);
    }

    public Consultation withCompteRendu(CompteRendu report) {
        return new Consultation(id, patientId, status, encounterClass, type, motif, startDate, endDate, doctor,
                organization, observations, diagnoses, procedures, prescriptions, report, attachedDocuments);
    }

    public Consultation withPrescriptions(List<Prescription> entries) {
        return new Consultation(id, patientId, status, encounterClass, type, motif, startDate, endDate, doctor,
                organization, observations, diagnoses, procedures, entries, compteRendu, attachedDocuments);
    }

    public record Doctor(String inpe, String nom, String prenom, String specialite) {
    }

    public record Organization(@Field("id") String id, String nom, String type) {
    }

    /** {@code value} is a number or a string (e.g. {@code "140/90"}). */
    public record Observation(
            @Field("id") String id,
            String code,
            String display,
            String category,
            Object value,
            String unit,
            Instant dateTime) {

        public Observation withId(String newId) {
            return new Observation(newId, code, display, category, value, unit, dateTime);
        }
    }

    public record Diagnosis(String code, String text, Integer rank) {
    }

    public record Procedure(@Field("id") String id, String code, String text, Instant date, String note) {
    }

    public record Prescription(
            @Field("id") String id,
            String medicament,
            @Field("atc_code") @JsonProperty("atc_code") String atcCode,
            String posologie,
            Double quantite,
            String unite,
            Integer dureeTraitement,
            Integer repeats,
            LocalDate validityStart,
            LocalDate validityEnd,
            String status,
            List<Dispensation> dispensations) {

        public Prescription withId(String newId) {
            return new Prescription(newId, medicament, atcCode, posologie, quantite, unite, dureeTraitement,
                    repeats, validityStart, validityEnd, status, dispensations);
        }
    }

    /**
     * One dispensation, written by the Topic C consumer (DPI_Reference.md §4.6). {@code identifier} is G2's
     * unique id of it, the replay key; {@code medicament} and {@code atcCode} are what was actually handed over.
     */
    public record Dispensation(
            @Field("id") String id,
            String identifier,
            Pharmacien pharmacien,
            Pharmacie pharmacie,
            Instant whenHandedOver,
            Double quantity,
            String medicament,
            @Field("atc_code") @JsonProperty("atc_code") String atcCode,
            Integer daysSupply,
            String status) {

        /** A dispensation without the Topic C fields, as it was stored before them. */
        public Dispensation(String id, Pharmacien pharmacien, Pharmacie pharmacie, Instant whenHandedOver,
                            Double quantity, Integer daysSupply, String status) {
            this(id, null, pharmacien, pharmacie, whenHandedOver, quantity, null, null, daysSupply, status);
        }
    }

    public record Pharmacien(String inpe, String nom) {
    }

    public record Pharmacie(@Field("id") String id, String nom) {
    }

    public record CompteRendu(
            String title,
            String status,
            String type,
            List<Section> sections,
            @Field("validated_by") @JsonProperty("validated_by") Validator validatedBy,
            @Field("validated_at") @JsonProperty("validated_at") Instant validatedAt,
            String source) {
    }

    public record Section(String title, String code, String text) {
    }

    public record Validator(String inpe, String nom) {
    }

    public record AttachedDocument(
            @Field("id") String id,
            String type,
            String format,
            @Field("storage_key") @JsonProperty("storage_key") String storageKey,
            @Field("uploaded_at") @JsonProperty("uploaded_at") Instant uploadedAt,
            @Field("uploaded_by") @JsonProperty("uploaded_by") String uploadedBy,
            String description) {
    }
}
