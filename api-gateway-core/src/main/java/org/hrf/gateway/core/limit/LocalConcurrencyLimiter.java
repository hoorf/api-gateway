package org.hrf.gateway.core.limit;

import org.hrf.gateway.spi.ConcurrencyLimiter;
import org.hrf.gateway.spi.ConcurrencyPermit;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Local semaphore-based concurrency limiter.
 */
public class LocalConcurrencyLimiter implements ConcurrencyLimiter {

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<String, Entry>();

    @Override
    public ConcurrencyPermit tryAcquire(String key, int limit, long waitTimeoutMs) {
        if (limit <= 0) {
            return new NoopPermit();
        }
        Entry entry = entries.compute(key, (k, old) -> {
            if (old == null || old.limit != limit) {
                return new Entry(limit);
            }
            return old;
        });
        boolean acquired;
        try {
            if (waitTimeoutMs <= 0L) {
                acquired = entry.semaphore.tryAcquire();
            } else {
                acquired = entry.semaphore.tryAcquire(waitTimeoutMs, TimeUnit.MILLISECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            acquired = false;
        }
        return acquired ? new SemaphorePermit(entry.semaphore) : null;
    }

    private static final class Entry {
        private final int limit;
        private final Semaphore semaphore;

        private Entry(int limit) {
            this.limit = limit;
            this.semaphore = new Semaphore(limit, true);
        }
    }

    private static final class SemaphorePermit implements ConcurrencyPermit {
        private final Semaphore semaphore;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private SemaphorePermit(Semaphore semaphore) {
            this.semaphore = semaphore;
        }

        @Override
        public void release() {
            if (released.compareAndSet(false, true)) {
                semaphore.release();
            }
        }

        @Override
        public boolean isReleased() {
            return released.get();
        }
    }

    public static final class NoopPermit implements ConcurrencyPermit {
        private final AtomicBoolean released = new AtomicBoolean(false);

        @Override
        public void release() {
            released.set(true);
        }

        @Override
        public boolean isReleased() {
            return released.get();
        }
    }
}
