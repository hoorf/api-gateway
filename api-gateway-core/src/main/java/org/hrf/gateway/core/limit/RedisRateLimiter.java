package org.hrf.gateway.core.limit;

import org.hrf.gateway.core.redis.RedisClient;
import org.hrf.gateway.spi.RateLimitResult;
import org.hrf.gateway.spi.RateLimiter;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Redis token bucket rate limiter using an atomic Lua script and Redis TIME.
 * Key format: {@code gw:rl:<key>} (hash fields tokens, last).
 */
public class RedisRateLimiter implements RateLimiter {

    private static final Logger LOG = Logger.getLogger(RedisRateLimiter.class.getName());

    private static final String SCRIPT =
            "local key = KEYS[1] " +
            "local qps = tonumber(ARGV[1]) " +
            "local burst = tonumber(ARGV[2]) " +
            "local ttl = tonumber(ARGV[3]) " +
            "local t = redis.call('TIME') " +
            "local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000) " +
            "local data = redis.call('HMGET', key, 'tokens', 'last') " +
            "local tokens = tonumber(data[1]) " +
            "local last = tonumber(data[2]) " +
            "if tokens == nil or last == nil then tokens = burst last = now end " +
            "if now > last then tokens = tokens + (now - last) * qps / 1000.0 end " +
            "if tokens > burst then tokens = burst end " +
            "local allowed = 0 " +
            "if tokens >= 1.0 then tokens = tokens - 1.0 allowed = 1 end " +
            "redis.call('HMSET', key, 'tokens', tostring(tokens), 'last', tostring(now)) " +
            "redis.call('PEXPIRE', key, ttl) " +
            "local remaining = math.floor(tokens) " +
            "local retry = 0 " +
            "local reset = 1 " +
            "if allowed == 0 then " +
            "  retry = math.ceil((1.0 - tokens) * 1000.0 / qps) " +
            "  if retry < 1 then retry = 1 end " +
            "  reset = retry " +
            "else " +
            "  reset = math.ceil((burst - tokens) * 1000.0 / qps) " +
            "  if reset < 1 then reset = 1 end " +
            "end " +
            "return {allowed, remaining, reset, retry}";

    private final RedisClient client;
    private final boolean failOpen;

    public RedisRateLimiter(RedisClient client, boolean failOpen) {
        this.client = client;
        this.failOpen = failOpen;
    }

    @Override
    public RateLimitResult tryAcquire(String key, long qps, long burst) {
        long effectiveBurst = burst > 0L ? burst : Math.max(1L, qps);
        if (qps <= 0L) {
            return new RateLimitResult(true, effectiveBurst, effectiveBurst, 1L, 0L);
        }
        long ttlMs = Math.max(1000L, Math.min(86_400_000L,
                (long) Math.ceil(effectiveBurst * 1000.0 / qps) * 2000L));
        try {
            List<String> keys = Collections.singletonList(client.key("rl:" + key));
            List<String> args = Arrays.asList(String.valueOf(qps), String.valueOf(effectiveBurst),
                    String.valueOf(ttlMs));
            Object raw = client.eval(SCRIPT, keys, args);
            if (raw instanceof List) {
                List<?> list = (List<?>) raw;
                boolean allowed = toLong(list.get(0)) == 1L;
                long remaining = toLong(list.get(1));
                long reset = toLong(list.get(2));
                long retry = toLong(list.get(3));
                return new RateLimitResult(allowed, effectiveBurst, remaining, reset, retry);
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Redis rate limiter failure, failOpen=" + failOpen, e);
        }
        if (failOpen) {
            return new RateLimitResult(true, effectiveBurst, effectiveBurst, 1L, 0L);
        }
        return new RateLimitResult(false, effectiveBurst, 0L, 1L, 1L);
    }

    private static long toLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        return value == null ? 0L : Long.parseLong(String.valueOf(value));
    }
}
