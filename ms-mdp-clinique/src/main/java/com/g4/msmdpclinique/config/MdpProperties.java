package com.g4.msmdpclinique.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties("mdp")
public record MdpProperties(Kafka kafka, Minio minio, Seed seed) {

    public record Kafka(Topics topics) {
        /**
         * {@code inboundB} / {@code inboundC}: G5's discharge topic and G2's dispensation topics (one per pharmacy
         * sector); the dead-letter topic of each is {@code <name>.dlq}.
         */
        public record Topics(String outboundA, String inboundB, List<String> inboundC) {
        }
    }

    public record Minio(String endpoint, String accessKey, String secretKey, String bucket) {
    }

    public record Seed(boolean enabled) {
    }
}
