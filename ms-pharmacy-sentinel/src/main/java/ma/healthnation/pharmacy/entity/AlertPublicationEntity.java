package ma.healthnation.pharmacy.entity;

import java.time.Instant;
import java.util.UUID;

/** Candidate delivery record linking a reviewed alert to an external publication channel. */
public record AlertPublicationEntity(
        UUID id,
        UUID alertId,
        String channel,
        String externalReference,
        String status,
        Instant requestedAt,
        Instant publishedAt) {
}
