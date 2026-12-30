package org.hrf.gateway.spi;

/**
 * Distributed/local token bucket rate limiter.
 */
public interface RateLimiter {

    /**
     * Attempts to consume one token from the bucket identified by {@code key}.
     * Implementations must be safe for concurrent calls.
     */
    RateLimitResult tryAcquire(String key, long qps, long burst);
}
