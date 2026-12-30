package org.hrf.gateway.core.auth;

import org.hrf.gateway.core.redis.RedisClient;
import org.hrf.gateway.spi.NonceStore;

import java.time.Duration;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Redis SET NX PX nonce store for distributed replay protection.
 */
public class RedisNonceStore implements NonceStore {

    private static final Logger LOG = Logger.getLogger(RedisNonceStore.class.getName());

    private final RedisClient client;
    private final boolean failOpen;

    public RedisNonceStore(RedisClient client, boolean failOpen) {
        this.client = client;
        this.failOpen = failOpen;
    }

    @Override
    public boolean saveIfAbsent(String key, Duration ttl) {
        long ttlMillis = Math.max(1L, ttl == null ? 0L : ttl.toMillis());
        try {
            return client.setIfAbsent(client.key("nonce:" + key), "1", ttlMillis);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Redis nonce store failure, failOpen=" + failOpen, e);
            return failOpen;
        }
    }
}
