package org.hrf.gateway.spi;

import java.time.Duration;

/**
 * Replay protection store: records a nonce only if it has not been seen.
 */
public interface NonceStore {

    /**
     * @return {@code true} if the key was absent and has now been stored with
     *         the given time-to-live; {@code false} if it already exists.
     */
    boolean saveIfAbsent(String key, Duration ttl);
}
