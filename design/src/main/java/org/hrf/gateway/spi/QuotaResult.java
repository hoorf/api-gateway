package org.hrf.gateway.spi;

/**
 * Result of consuming one unit of a periodic quota.
 */
public class QuotaResult {

    private final boolean allowed;
    private final long limit;
    private final long used;
    private final long remaining;
    private final long resetSeconds;

    public QuotaResult(boolean allowed, long limit, long used, long remaining, long resetSeconds) {
        this.allowed = allowed;
        this.limit = limit;
        this.used = used;
        this.remaining = Math.max(0L, remaining);
        this.resetSeconds = Math.max(0L, resetSeconds);
    }

    public boolean isAllowed() {
        return allowed;
    }

    public long getLimit() {
        return limit;
    }

    public long getUsed() {
        return used;
    }

    public long getRemaining() {
        return remaining;
    }

    public long getResetSeconds() {
        return resetSeconds;
    }
}
