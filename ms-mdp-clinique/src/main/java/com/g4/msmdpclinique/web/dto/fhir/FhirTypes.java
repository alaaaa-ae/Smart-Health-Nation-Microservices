package com.g4.msmdpclinique.web.dto.fhir;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/** Shared FHIR R4 primitive structures. */
public final class FhirTypes {

    private FhirTypes() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Coding(String system, String code, String display) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CodeableConcept(List<Coding> coding, String text) {
        public static CodeableConcept ofCode(String code) {
            return new CodeableConcept(List.of(new Coding(null, code, null)), null);
        }

        public static CodeableConcept of(String code, String display, String text) {
            List<Coding> codings = (code != null || display != null)
                    ? List.of(new Coding(null, code, display))
                    : null;
            return new CodeableConcept(codings, text);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Reference(String reference, String display) {
        public static Reference of(String reference) {
            return new Reference(reference, null);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Quantity(Double value, String unit) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Annotation(String text) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Attachment(String contentType, String url, String title, String data) {
        /** What S4 emits points at the file by URL; inline base64 {@code data} only comes in (Topic B). */
        public Attachment(String contentType, String url, String title) {
            this(contentType, url, title, null);
        }
    }
}
