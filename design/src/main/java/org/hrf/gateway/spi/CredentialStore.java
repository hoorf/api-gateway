package org.hrf.gateway.spi;

import java.util.Collections;
import java.util.List;

/**
 * Source of application credentials (local config/DB with cache, or any
 * external credential service).
 */
public interface CredentialStore {

    AppCredential get(String appId);

    /** Optional revocation hook; implementations that support revocation override it. */
    default void revoke(String appId) {
    }

    /** Whether runtime write operations (create/update/rotate/revoke) are supported. */
    default boolean isWritable() {
        return false;
    }

    /** Runtime upsert; read-only implementations reject by default. */
    default void put(AppCredential credential) {
        throw new UnsupportedOperationException("credential store is read-only");
    }

    /** Lists active credentials (without revoked tombstones); read-only default is empty. */
    default List<AppCredential> list() {
        return Collections.emptyList();
    }
}
