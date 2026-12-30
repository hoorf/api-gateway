package org.hrf.gateway.spi;

/**
 * Concurrency limiter. Implementations either use a local semaphore or a
 * distributed lease (e.g. Redis ZSET with expiry).
 */
public interface ConcurrencyLimiter {

    /**
     * Tries to acquire a permit for {@code key}, waiting up to
     * {@code waitTimeoutMs} milliseconds ({@code 0} means fail immediately).
     *
     * @return the permit, or {@code null} when no permit could be acquired
     */
    ConcurrencyPermit tryAcquire(String key, int limit, long waitTimeoutMs);
}
