package com.g4.msmdpclinique.service;

import org.springframework.data.mongodb.core.MongoOperations;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import java.time.Instant;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The Topic B events already applied, by {@code eventId}: delivery is at least once. A technical collection like
 * {@code counters}, not part of the data model.
 */
@Component
public class ProcessedEventStore {

    static final String COLLECTION = "topic_b_events";

    private final MongoOperations mongo;

    public ProcessedEventStore(MongoOperations mongo) {
        this.mongo = mongo;
    }

    public boolean seen(String eventId) {
        return mongo.exists(Query.query(where("_id").is(eventId)), COLLECTION);
    }

    /** Only once the event is applied: one that failed half-way is applied again. */
    public void mark(String eventId) {
        mongo.upsert(Query.query(where("_id").is(eventId)), new Update().setOnInsert("processedAt", Instant.now()),
                COLLECTION);
    }
}
