package com.g4.msaigrc.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** Service principals permitted to use the read-only cross-service AI integration API. */
@Component
@ConfigurationProperties(prefix = "app.integration")
public class IntegrationClientProperties {
    private String clients = "ms-macert-soc";

    public String getClients() {
        return clients;
    }

    public void setClients(String clients) {
        this.clients = clients;
    }

    public Set<String> clientSubjects() {
        if (clients == null || clients.isBlank()) return Set.of();
        return Arrays.stream(clients.split(","))
                .map(String::trim)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    public boolean trustsSubject(String subject) {
        return subject != null && clientSubjects().contains(subject);
    }
}
