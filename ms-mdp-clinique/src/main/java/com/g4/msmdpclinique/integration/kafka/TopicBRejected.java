package com.g4.msmdpclinique.integration.kafka;

/**
 * A Topic B message S4 refuses for good: it goes to the dead-letter topic and is audited with {@code outcome=4}.
 * Only one case exists: the message is unreadable or unusable ({@link #INVALID_EVENT}). A failure that a retry may
 * cure (MongoDB away...) is never this type.
 */
public class TopicBRejected extends RuntimeException {

    public static final String INVALID_EVENT = "invalid_event";

    private final String source;

    /** @param source the G5 service the message names, or null when it could not be read */
    public TopicBRejected(String source, String message) {
        super(message);
        this.source = source;
    }

    public String source() {
        return source;
    }
}
