package com.g4.msaigrc.api.dto;

import com.g4.msaigrc.domain.RiskClass;

import java.util.UUID;

/** Minimal inventory item exposed to approved integrations for incident correlation. */
public record RegisteredAiSummaryResponse(UUID aiId, String name, String version, RiskClass riskClass) { }
