package com.g4.msmdpclinique.fhir.mapper;

import com.g4.msmdpclinique.entity.Consultation;
import com.g4.msmdpclinique.web.BadRequestException;
import com.g4.msmdpclinique.web.dto.fhir.FhirDocumentReference;
import com.g4.msmdpclinique.web.dto.fhir.FhirTypes;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static com.g4.msmdpclinique.fhir.mapper.FhirValues.PATIENT_REFERENCE;
import static com.g4.msmdpclinique.fhir.mapper.FhirValues.only;
import static com.g4.msmdpclinique.fhir.mapper.FhirValues.referencedId;

@Component
public class DocumentReferenceMapper {

    /** Where an attached file is served (FileReadController): the URL of a DocumentReference is this plus its key. */
    public static final String FILES_URL = "/fhir/v1/mdp/files/";

    static final Set<String> TYPES = Set.of("lab_report", "imaging", "ordonnance_pdf", "compte_rendu_pdf",
            "other");
    private static final Pattern ENCOUNTER_REFERENCE = Pattern.compile("Encounter/([A-Za-z0-9.-]{1,64})");
    private static final int MAX_DESCRIPTION = 500;

    public FhirDocumentReference toFhir(Consultation.AttachedDocument document, String patientId, String encounterId) {
        List<FhirTypes.Reference> authors = document.uploadedBy() == null
                ? null
                : List.of(FhirTypes.Reference.of(authorReference(document.uploadedBy())));

        return new FhirDocumentReference(
                "DocumentReference",
                document.id(),
                "current",
                FhirTypes.CodeableConcept.ofCode(document.type()),
                FhirMappingSupport.patientRef(patientId),
                FhirMappingSupport.formatInstant(document.uploadedAt()),
                authors,
                document.description(),
                List.of(new FhirDocumentReference.Content(new FhirTypes.Attachment(
                        FhirMappingSupport.mimeTypeForFormat(document.format()),
                        // A document Topic B sent without a file we can store has no URL.
                        document.storageKey() == null ? null : FILES_URL + document.storageKey(),
                        document.description()))),
                encounterId == null
                        ? null
                        : new FhirDocumentReference.Context(List.of(FhirMappingSupport.encounterRef(encounterId))));
    }

    // --- write side ----------------------------------------------------------------------------------------

    /** The attachment format (pdf, dicom, jpeg, png) of a content type, or null when it is not accepted. */
    public static String formatOf(String contentType) {
        return FhirMappingSupport.formatForMimeType(contentType);
    }

    public String patientId(FhirDocumentReference document) {
        return referencedId(document.subject() == null ? null : document.subject().reference(),
                PATIENT_REFERENCE, "subject.reference", "Patient/{id}");
    }

    public String encounterId(FhirDocumentReference document) {
        FhirTypes.Reference encounter = document.context() == null || document.context().encounter() == null
                ? null
                : only(document.context().encounter(), "context.encounter");
        return referencedId(encounter == null ? null : encounter.reference(), ENCOUNTER_REFERENCE,
                "context.encounter.reference", "Encounter/{id}");
    }

    /**
     * The reference to store. S4 gives it its id, its upload time and its author, so the payload's own
     * {@code id}, {@code date} and {@code author} are ignored.
     */
    public Consultation.AttachedDocument fromFhir(FhirDocumentReference document) {
        if (!"DocumentReference".equals(document.resourceType())) {
            throw new BadRequestException("resourceType doit valoir « DocumentReference ».");
        }
        if (document.status() != null && !"current".equals(document.status())) {
            throw new BadRequestException("status doit être absent ou valoir current.");
        }
        String type = typeCode(document.type());
        if (type == null || !TYPES.contains(type)) {
            throw new BadRequestException("type doit valoir lab_report, imaging, ordonnance_pdf, compte_rendu_pdf ou other.");
        }
        FhirDocumentReference.Content content = only(document.content(), "content");
        FhirTypes.Attachment attachment = content == null ? null : content.attachment();
        if (attachment == null || attachment.url() == null || attachment.url().isBlank()) {
            throw new BadRequestException("content.attachment.url est obligatoire.");
        }
        String format = formatOf(attachment.contentType());
        if (format == null) {
            throw new BadRequestException(
                    "content.attachment.contentType doit valoir application/pdf, application/dicom, image/jpeg ou image/png.");
        }
        String description = document.description() != null ? document.description() : attachment.title();
        if (description != null && description.length() > MAX_DESCRIPTION) {
            throw new BadRequestException("description ne peut pas dépasser " + MAX_DESCRIPTION + " caractères.");
        }
        return new Consultation.AttachedDocument(null, type, format, storageKey(attachment.url()), null, null,
                description == null || description.isBlank() ? null : description.trim());
    }

    static String typeCode(FhirTypes.CodeableConcept type) {
        if (type == null) {
            return null;
        }
        if (type.coding() != null && !type.coding().isEmpty() && type.coding().get(0) != null
                && type.coding().get(0).code() != null) {
            return type.coding().get(0).code();
        }
        return type.text();
    }

    /** The key, from either the URL the read side gives or the key that an upload returned. */
    private static String storageKey(String url) {
        String key = url.trim();
        if (key.startsWith(FILES_URL)) {
            key = key.substring(FILES_URL.length());
        }
        if (key.isBlank() || key.startsWith("/") || key.contains("..")) {
            throw new BadRequestException("content.attachment.url doit désigner une clé de fichier valide.");
        }
        return key;
    }

    private static String authorReference(String uploadedBy) {
        return uploadedBy.startsWith("INPE") ? "Practitioner/" + uploadedBy : "Organization/" + uploadedBy;
    }
}
