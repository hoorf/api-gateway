package org.hrf.gateway.core.limit;

import org.hrf.gateway.spi.QuotaCounter;
import org.hrf.gateway.spi.QuotaResult;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Local periodic quota counter with lazy expiry.
 */
public class LocalQuotaCounter implements QuotaCounter {

    private final ConcurrentHashMap<String, Counter> counters = new ConcurrentHashMap<String, Counter>();
    private final LongSupplier clockMillis;

    public LocalQuotaCounter() {
        this(new LongSupplier() {
            @Override
            public long getAsLong() {
                return System.currentTimeMillis();
            }
        });
    }

    public LocalQuotaCounter(LongSupplier clockMillis) {
        this.clockMillis = clockMillis;
    }

    @Override
    public QuotaResult tryConsume(String key, long limit, long ttlSeconds) {
        final long now = clockMillis.getAsLong();
        final long ttlMillis = Math.max(1L, ttlSeconds) * 1000L;
        final long expireAt = now + ttlMillis;
        Counter counter = counters.compute(key, (k, old) -> {
            if (old == null || old.expireAt <= now) {
                return new Counter(expireAt);
            }
            return old;
        });
        long used;
        long resetSeconds;
        boolean allowed = false;
        synchronized (counter) {
            if (limit > 0L && counter.count < limit) {
                counter.count++;
                allowed = true;
            }
            used = counter.count;
            resetSeconds = Math.max(1L, (counter.expireAt - now + 999L) / 1000L);
        }
        long remaining = Math.max(0L, limit - used);
        return new QuotaResult(allowed, limit, used, remaining, resetSeconds);
    }

    public int counterCount() {
        return counters.size();
    }

    private static final class Counter {
        private final long expireAt;
        private long count;

        private Counter(long expireAt) {
            this.expireAt = expireAt;
        }
    }
}
