package com.g4.msaigrc.api.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Fixed Health Data Hub envelope with service-specific aggregate data. */
public record SupervisionStatsResponse(
        String source,
        @JsonProperty("genere_le") Instant genereLe,
        List<Element> elements) {

    public record Element(String code, String libelle, String affichage, Map<String, Object> donnees) { }
}
