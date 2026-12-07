package com.g1.msidentiteins.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** One-time nonce the virtual card must sign. The PIN and the private key are not stored. */
@Entity
@Table(name = "dgsn_auth_challenge")
public class DgsnAuthChallenge {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 16)
    private String cnie;

    @Column(nullable = false, length = 64)
    private String nonce;

    /** Exact UTF-8 string the card signs. Rebuilt by the server, never taken from the client. */
    @Column(nullable = false, length = 200)
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private DgsnChallengeStatus status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getCnie() {
        return cnie;
    }

    public void setCnie(String cnie) {
        this.cnie = cnie;
    }

    public String getNonce() {
        return nonce;
    }

    public void setNonce(String nonce) {
        this.nonce = nonce;
    }

    public String getPayload() {
        return payload;
    }

    public void setPayload(String payload) {
        this.payload = payload;
    }

    public DgsnChallengeStatus getStatus() {
        return status;
    }

    public void setStatus(DgsnChallengeStatus status) {
        this.status = status;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }
}
