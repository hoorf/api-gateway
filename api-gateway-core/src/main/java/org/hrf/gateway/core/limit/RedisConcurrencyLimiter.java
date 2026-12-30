package org.hrf.gateway.core.limit;

import org.hrf.gateway.core.config.RedisSettings;
import org.hrf.gateway.core.redis.RedisClient;
import org.hrf.gateway.spi.ConcurrencyLimiter;
import org.hrf.gateway.spi.ConcurrencyPermit;

import java.io.Closeable;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Distributed concurrency limiter using a Redis ZSET lease:
 * acquire removes expired leases, checks cardinality and adds
 * {@code requestId -> now + leaseTtl}; a heartbeat renews active leases and
 * release removes the member. Key format: {@code gw:conc:<key>}.
 */
public class RedisConcurrencyLimiter implements ConcurrencyLimiter, Closeable {

    private static final Logger LOG = Logger.getLogger(RedisConcurrencyLimiter.class.getName());

    private static final String ACQUIRE_SCRIPT =
            "local t = redis.call('TIME') " +
            "local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000) " +
            "local key = KEYS[1] " +
            "local limit = tonumber(ARGV[1]) " +
            "local lease = tonumber(ARGV[2]) " +
            "local member = ARGV[3] " +
            "redis.call('ZREMRANGEBYSCORE', key, 0, now) " +
            "if redis.call('ZCARD', key) < limit then " +
            "  redis.call('ZADD', key, now + lease, member) " +
            "  redis.call('PEXPIRE', key, lease * 2) " +
            "  return 1 " +
            "end " +
            "return 0";

    private static final String RELEASE_SCRIPT =
            "return redis.call('ZREM', KEYS[1], ARGV[1])";

    private static final String RENEW_SCRIPT =
            "local t = redis.call('TIME') " +
            "local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000) " +
            "local key = KEYS[1] " +
            "local member = ARGV[1] " +
            "local lease = tonumber(ARGV[2]) " +
            "if redis.call('ZSCORE', key, member) then " +
            "  redis.call('ZADD', key, now + lease, member) " +
            "  redis.call('PEXPIRE', key, lease * 2) " +
            "  return 1 " +
            "end " +
            "return 0";

    private final RedisClient client;
    private final RedisSettings settings;
    private final boolean failOpen;
    private final long leaseTtlMs;
    private final long heartbeatIntervalMs;
    private final ConcurrentHashMap<String, RedisPermit> activePermits =
            new ConcurrentHashMap<String, RedisPermit>();
    private final Object heartbeatLock = new Object();
    private volatile ScheduledExecutorService heartbeatScheduler;

    public RedisConcurrencyLimiter(RedisClient client, RedisSettings settings) {
        this.client = client;
        this.settings = settings;
        this.failOpen = settings.isFailOpen();
        this.leaseTtlMs = Math.max(1000L, settings.getLeaseTtlMs());
        long configured = Math.max(1000L, settings.getHeartbeatIntervalMs());
        this.heartbeatIntervalMs = Math.max(1000L, Math.min(configured, leaseTtlMs / 3L));
    }

    @Override
    public ConcurrencyPermit tryAcquire(String key, int limit, long waitTimeoutMs) {
        if (limit <= 0) {
            return new LocalConcurrencyLimiter.NoopPermit();
        }
        long deadline = System.currentTimeMillis() + Math.max(0L, waitTimeoutMs);
        while (true) {
            String redisKey = client.key("conc:" + key);
            String member = UUID.randomUUID().toString();
            try {
                Object result = client.eval(ACQUIRE_SCRIPT, Collections.singletonList(redisKey),
                        Arrays.asList(String.valueOf(limit), String.valueOf(leaseTtlMs), member));
                if (result instanceof Number && ((Number) result).longValue() == 1L) {
                    RedisPermit permit = new RedisPermit(redisKey, member);
                    activePermits.put(permit.id, permit);
                    startHeartbeatIfNeeded();
                    return permit;
                }
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Redis concurrency limiter failure, failOpen=" + failOpen, e);
                if (failOpen) {
                    return new LocalConcurrencyLimiter.NoopPermit();
                }
                return null;
            }
            if (waitTimeoutMs <= 0L || System.currentTimeMillis() >= deadline) {
                return null;
            }
            try {
                Thread.sleep(Math.min(50L, Math.max(1L, deadline - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
    }

    private void startHeartbeatIfNeeded() {
        if (heartbeatScheduler != null) {
            return;
        }
        synchronized (heartbeatLock) {
            if (heartbeatScheduler != null) {
                return;
            }
            ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread thread = new Thread(r, "gateway-redis-lease-heartbeat");
                    thread.setDaemon(true);
                    return thread;
                }
            });
            scheduler.scheduleAtFixedRate(new Runnable() {
                @Override
                public void run() {
                    renewActiveLeases();
                }
            }, heartbeatIntervalMs, heartbeatIntervalMs, TimeUnit.MILLISECONDS);
            heartbeatScheduler = scheduler;
        }
    }

    private void renewActiveLeases() {
        for (Map.Entry<String, RedisPermit> entry : activePermits.entrySet()) {
            RedisPermit permit = entry.getValue();
            if (permit.released.get()) {
                activePermits.remove(entry.getKey());
                continue;
            }
            try {
                client.eval(RENEW_SCRIPT, Collections.singletonList(permit.redisKey),
                        Arrays.asList(permit.member, String.valueOf(leaseTtlMs)));
            } catch (Exception e) {
                LOG.log(Level.FINE, "Redis lease renewal failed", e);
            }
        }
    }

    @Override
    public void close() {
        ScheduledExecutorService scheduler = heartbeatScheduler;
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    private final class RedisPermit implements ConcurrencyPermit {
        private final String id = UUID.randomUUID().toString();
        private final String redisKey;
        private final String member;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private RedisPermit(String redisKey, String member) {
            this.redisKey = redisKey;
            this.member = member;
        }

        @Override
        public void release() {
            if (!released.compareAndSet(false, true)) {
                return;
            }
            activePermits.remove(id);
            try {
                client.eval(RELEASE_SCRIPT, Collections.singletonList(redisKey),
                        Collections.singletonList(member));
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Redis concurrency release failure", e);
            }
        }

        @Override
        public boolean isReleased() {
            return released.get();
        }
    }
}
