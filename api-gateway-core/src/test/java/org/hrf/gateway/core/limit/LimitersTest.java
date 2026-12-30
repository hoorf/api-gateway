package org.hrf.gateway.core.limit;

import org.hrf.gateway.spi.ConcurrencyPermit;
import org.hrf.gateway.spi.QuotaResult;
import org.hrf.gateway.spi.RateLimitResult;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LimitersTest {

    @Test
    public void tokenBucketAllowsBurstThenRefills() {
        final AtomicLong nanos = new AtomicLong(1_000_000_000L);
        LocalRateLimiter limiter = new LocalRateLimiter(nanos::get);
        RateLimitResult first = limiter.tryAcquire("api", 2, 2);
        RateLimitResult second = limiter.tryAcquire("api", 2, 2);
        RateLimitResult third = limiter.tryAcquire("api", 2, 2);
        assertTrue(first.isAllowed());
        assertTrue(second.isAllowed());
        assertEquals(0, second.getRemaining());
        assertFalse(third.isAllowed());
        assertTrue(third.getRetryAfterSeconds() >= 1);

        // after 500ms at 2 qps exactly one token is refilled
        nanos.addAndGet(500_000_000L);
        assertTrue(limiter.tryAcquire("api", 2, 2).isAllowed());
        assertFalse(limiter.tryAcquire("api", 2, 2).isAllowed());

        // full second later the bucket is full again
        nanos.addAndGet(1_000_000_000L);
        assertTrue(limiter.tryAcquire("api", 2, 2).isAllowed());
        assertTrue(limiter.tryAcquire("api", 2, 2).isAllowed());
        assertFalse(limiter.tryAcquire("api", 2, 2).isAllowed());
    }

    @Test
    public void tokenBucketHasIndependentKeys() {
        LocalRateLimiter limiter = new LocalRateLimiter(() -> 0L);
        assertTrue(limiter.tryAcquire("a", 1, 1).isAllowed());
        assertFalse(limiter.tryAcquire("a", 1, 1).isAllowed());
        assertTrue(limiter.tryAcquire("b", 1, 1).isAllowed());
    }

    @Test
    public void quotaAllowsUpToLimitAndResetsAfterTtl() {
        final AtomicLong millis = new AtomicLong(100_000L);
        LocalQuotaCounter counter = new LocalQuotaCounter(millis::get);
        QuotaResult first = counter.tryConsume("daily:api", 2, 60);
        QuotaResult second = counter.tryConsume("daily:api", 2, 60);
        QuotaResult third = counter.tryConsume("daily:api", 2, 60);
        assertTrue(first.isAllowed());
        assertEquals(1, first.getRemaining());
        assertTrue(second.isAllowed());
        assertEquals(0, second.getRemaining());
        assertFalse(third.isAllowed());
        assertEquals(2, third.getUsed());

        millis.addAndGet(61_000L);
        QuotaResult afterReset = counter.tryConsume("daily:api", 2, 60);
        assertTrue(afterReset.isAllowed());
        assertEquals(1, afterReset.getUsed());
    }

    @Test
    public void concurrencyAcquiresReleasesAndIsIdempotent() {
        LocalConcurrencyLimiter limiter = new LocalConcurrencyLimiter();
        ConcurrencyPermit first = limiter.tryAcquire("api", 1, 0);
        assertNotNull(first);
        assertNull(limiter.tryAcquire("api", 1, 0));
        first.release();
        first.release(); // idempotent
        assertTrue(first.isReleased());
        ConcurrencyPermit second = limiter.tryAcquire("api", 1, 0);
        assertNotNull(second);
        second.release();

        ConcurrencyPermit unlimited = limiter.tryAcquire("api", 0, 0);
        assertNotNull(unlimited);
        unlimited.release();
    }

    @Test
    public void concurrencyWaitTimeout() throws Exception {
        final LocalConcurrencyLimiter limiter = new LocalConcurrencyLimiter();
        final ConcurrencyPermit held = limiter.tryAcquire("api", 1, 0);
        assertNotNull(held);
        assertNull(limiter.tryAcquire("api", 1, 30));

        Thread releaser = new Thread(() -> {
            try {
                Thread.sleep(80);
            } catch (InterruptedException ignored) {
            }
            held.release();
        });
        releaser.start();
        ConcurrencyPermit waited = limiter.tryAcquire("api", 1, 1000);
        assertNotNull(waited);
        waited.release();
        releaser.join();
    }
}
