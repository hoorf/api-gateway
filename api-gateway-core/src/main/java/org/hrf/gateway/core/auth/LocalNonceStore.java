package org.hrf.gateway.core.auth;

import org.hrf.gateway.spi.NonceStore;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * In-memory nonce store with per-entry expiry and lazy cleanup.
 */
public class LocalNonceStore implements NonceStore {

    private final ConcurrentHashMap<String, Long> expirations = new ConcurrentHashMap<String, Long>();
    private final LongSupplier clockMillis;
    private final AtomicLong operations = new AtomicLong();

    public LocalNonceStore() {
        this(new LongSupplier() {
            @Override
            public long getAsLong() {
                return System.currentTimeMillis();
            }
        });
    }

    public LocalNonceStore(LongSupplier clockMillis) {
        this.clockMillis = clockMillis;
    }

    @Override
    public boolean saveIfAbsent(String key, Duration ttl) {
        if (key == null) {
            return false;
        }
        final long now = clockMillis.getAsLong();
        final long expireAt = now + Math.max(1L, ttl == null ? 0L : ttl.toMillis());
        if ((operations.incrementAndGet() & 0xFFL) == 0L) {
            purge(now);
        }
        final boolean[] added = new boolean[1];
        expirations.compute(key, (k, old) -> {
            if (old == null || old <= now) {
                added[0] = true;
                return expireAt;
            }
            return old;
        });
        return added[0];
    }

    private void purge(long now) {
        Iterator<Map.Entry<String, Long>> it = expirations.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() <= now) {
                it.remove();
            }
        }
    }

    public int size() {
        return expirations.size();
    }
}
