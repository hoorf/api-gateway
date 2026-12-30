package org.hrf.gateway.spi;

/**
 * Source of application credentials (local config/DB with cache, or any
 * external credential service).
 */
public interface CredentialStore {

    AppCredential get(String appId);

    /** Optional revocation hook; implementations that support revocation override it. */
    default void revoke(String appId) {
    }
}
