package org.hrf.gateway.core.auth;

/** Computed runtime status of a credential. */
public enum CredentialStatus {
    ACTIVE,
    DISABLED,
    EXPIRED,
    REVOKED
}
