package com.g4.msmdpclinique.integration.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.g4.msmdpclinique.fhir.mapper.DischargeBundleMapper;
import com.g4.msmdpclinique.web.BadRequestException;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * Reads a Topic B message and checks that it can be stored: an {@code eventId}, and in the Bundle the values every
 * later step relies on (checked by {@link DischargeBundleMapper}). Anything else G5 sends is ignored.
 */
@Component
public class TopicBMessageReader {

    private static final int MAX_EVENT_ID = 200;

    private final ObjectMapper json;
    private final DischargeBundleMapper mapper;

    public TopicBMessageReader(ObjectMapper json, DischargeBundleMapper mapper) {
        // The envelope and the Bundle carry many values we do not store: never refuse for them.
        this.json = json.copy().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.mapper = mapper;
    }

    /** A readable message. */
    public record Finalized(String eventId, DischargeBundleMapper.Discharge discharge) {
    }

    /** @throws TopicBRejected when the message is unreadable or cannot be stored */
    public Finalized read(String payload) {
        if (payload == null || payload.isBlank()) {
            throw rejected("Message vide.");
        }
        TopicBMessage message;
        try {
            message = json.readValue(payload, TopicBMessage.class);
        } catch (JsonProcessingException e) {
            throw rejected("Message illisible : " + e.getOriginalMessage());
        }
        if (message == null) {
            throw rejected("Message vide.");
        }
        String eventId = message.eventId();
        if (eventId == null || eventId.isBlank() || eventId.length() > MAX_EVENT_ID) {
            throw rejected("eventId est obligatoire.");
        }
        try {
            String fallbackId = "g5-" + (message.dischargeId() == null ? "discharge" : message.dischargeId());
            return new Finalized(eventId,
                    mapper.map(message.bundle(), occurredAt(message.occurredAt()), fallbackId));
        } catch (BadRequestException | IllegalArgumentException invalid) {
            throw rejected(invalid.getMessage());
        }
    }

    private static Instant occurredAt(String value) {
        try {
            return value == null ? null : OffsetDateTime.parse(value).toInstant().truncatedTo(ChronoUnit.MILLIS);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** G5's envelope names no producing service, so the audit says {@code unknown}. */
    private static TopicBRejected rejected(String message) {
        return new TopicBRejected(null, message);
    }
}
