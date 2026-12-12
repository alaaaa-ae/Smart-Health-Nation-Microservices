package com.g4.msmdpclinique.integration.kafka;

import com.g4.msmdpclinique.web.dto.fhir.FhirBundle;

/**
 * G5's Topic B envelope ({@code g5.discharge.final-bundle.finalized}, schema version 1): a finalized discharge as a
 * FHIR R4 collection Bundle. Delivery is at least once, so {@code eventId} is the deduplication key. What the Bundle
 * holds is read by {@code DischargeBundleMapper}.
 */
public record TopicBMessage(String eventId, String eventType, Integer schemaVersion, String occurredAt,
                            Long dischargeId, FhirBundle bundle) {
}
