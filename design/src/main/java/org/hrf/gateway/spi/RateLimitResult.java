package org.hrf.gateway.spi;

/**
 * Result of one token-bucket acquisition attempt.
 */
public class RateLimitResult {

    private final boolean allowed;
    private final long limit;
    private final long remaining;
    private final long resetSeconds;
    private final long retryAfterSeconds;

    public RateLimitResult(boolean allowed, long limit, long remaining, long resetSeconds, long retryAfterSeconds) {
        this.allowed = allowed;
        this.limit = limit;
        this.remaining = Math.max(0L, remaining);
        this.resetSeconds = Math.max(0L, resetSeconds);
        this.retryAfterSeconds = Math.max(0L, retryAfterSeconds);
    }

    public boolean isAllowed() {
        return allowed;
    }

    public long getLimit() {
        return limit;
    }

    public long getRemaining() {
        return remaining;
    }

    public long getResetSeconds() {
        return resetSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
