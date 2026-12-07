package com.g1.msidentiteins.entity;

/** Lifecycle of one simulated DGSN authentication challenge. */
public enum DgsnChallengeStatus {
    /** Nonce issued, signature not checked yet. */
    OPEN,
    /** Signature accepted and the citizen still has to consent. */
    AWAITING_CONSENT,
    /** Consent accepted and a platform session was opened. */
    CONSUMED,
    /** Signature, revocation, account or expiry check failed. */
    FAILED
}
