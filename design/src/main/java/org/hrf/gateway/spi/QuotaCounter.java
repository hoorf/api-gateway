package org.hrf.gateway.spi;

/**
 * Periodic quota counter (daily / monthly).
 */
public interface QuotaCounter {

    /**
     * Atomically increments the counter for {@code key} and checks it against
     * {@code limit}. On first increment the key expires after {@code ttlSeconds}.
     */
    QuotaResult tryConsume(String key, long limit, long ttlSeconds);
}
