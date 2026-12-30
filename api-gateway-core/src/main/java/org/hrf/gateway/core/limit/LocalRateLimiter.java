package org.hrf.gateway.core.limit;

import org.hrf.gateway.spi.RateLimitResult;
import org.hrf.gateway.spi.RateLimiter;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Local in-memory token bucket rate limiter with lazy bucket creation.
 */
public class LocalRateLimiter implements RateLimiter {

    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<String, Bucket>();
    private final LongSupplier nanoClock;

    public LocalRateLimiter() {
        this(new LongSupplier() {
            @Override
            public long getAsLong() {
                return System.nanoTime();
            }
        });
    }

    public LocalRateLimiter(LongSupplier nanoClock) {
        this.nanoClock = nanoClock;
    }

    @Override
    public RateLimitResult tryAcquire(String key, long qps, long burst) {
        long effectiveBurst = burst > 0L ? burst : Math.max(1L, qps);
        if (qps <= 0L) {
            return new RateLimitResult(true, effectiveBurst, effectiveBurst, 1L, 0L);
        }
        final long now = nanoClock.getAsLong();
        Bucket bucket = buckets.compute(key, (k, old) -> {
            if (old == null || old.qps != qps || old.burst != effectiveBurst) {
                return new Bucket(qps, effectiveBurst, now);
            }
            return old;
        });
        synchronized (bucket) {
            if (now > bucket.lastNanos) {
                double refill = (now - bucket.lastNanos) * (double) qps / 1_000_000_000.0;
                bucket.tokens = Math.min((double) effectiveBurst, bucket.tokens + refill);
                bucket.lastNanos = now;
            }
            boolean allowed = bucket.tokens >= 1.0;
            if (allowed) {
                bucket.tokens -= 1.0;
            }
            long remaining = (long) Math.floor(bucket.tokens);
            long resetSeconds;
            long retryAfterSeconds;
            if (allowed) {
                double missing = effectiveBurst - bucket.tokens;
                resetSeconds = Math.max(1L, (long) Math.ceil(missing * 1000.0 / qps));
                retryAfterSeconds = 0L;
            } else {
                double waitMillis = (1.0 - bucket.tokens) * 1000.0 / qps;
                retryAfterSeconds = Math.max(1L, (long) Math.ceil(waitMillis / 1000.0));
                resetSeconds = retryAfterSeconds;
            }
            return new RateLimitResult(allowed, effectiveBurst, remaining, resetSeconds, retryAfterSeconds);
        }
    }

    public int bucketCount() {
        return buckets.size();
    }

    private static final class Bucket {
        private final long qps;
        private final long burst;
        private double tokens;
        private long lastNanos;

        private Bucket(long qps, long burst, long nowNanos) {
            this.qps = qps;
            this.burst = burst;
            this.tokens = burst;
            this.lastNanos = nowNanos;
        }
    }
}
