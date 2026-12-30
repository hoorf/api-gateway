package org.hrf.gateway.core.limit;

import org.hrf.gateway.core.redis.RedisClient;
import org.hrf.gateway.spi.QuotaCounter;
import org.hrf.gateway.spi.QuotaResult;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Redis periodic quota counter. Key format: {@code gw:quota:<key>}.
 */
public class RedisQuotaCounter implements QuotaCounter {

    private static final Logger LOG = Logger.getLogger(RedisQuotaCounter.class.getName());

    private static final String SCRIPT =
            "local key = KEYS[1] " +
            "local limit = tonumber(ARGV[1]) " +
            "local ttl = tonumber(ARGV[2]) " +
            "local count = tonumber(redis.call('GET', key) or '0') " +
            "local allowed = 0 " +
            "if limit > 0 and count < limit then " +
            "  count = redis.call('INCR', key) " +
            "  if count == 1 then redis.call('EXPIRE', key, ttl) end " +
            "  allowed = 1 " +
            "end " +
            "local ttlLeft = redis.call('TTL', key) " +
            "if ttlLeft < 0 then " +
            "  if allowed == 1 then redis.call('EXPIRE', key, ttl) end " +
            "  ttlLeft = ttl " +
            "end " +
            "return {allowed, count, ttlLeft}";

    private final RedisClient client;
    private final boolean failOpen;

    public RedisQuotaCounter(RedisClient client, boolean failOpen) {
        this.client = client;
        this.failOpen = failOpen;
    }

    @Override
    public QuotaResult tryConsume(String key, long limit, long ttlSeconds) {
        long ttl = Math.max(1L, ttlSeconds);
        try {
            List<String> keys = Collections.singletonList(client.key("quota:" + key));
            List<String> args = Arrays.asList(String.valueOf(limit), String.valueOf(ttl));
            Object raw = client.eval(SCRIPT, keys, args);
            if (raw instanceof List) {
                List<?> list = (List<?>) raw;
                boolean allowed = toLong(list.get(0)) == 1L;
                long used = toLong(list.get(1));
                long ttlLeft = Math.max(1L, toLong(list.get(2)));
                return new QuotaResult(allowed, limit, used, Math.max(0L, limit - used), ttlLeft);
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Redis quota counter failure, failOpen=" + failOpen, e);
        }
        if (failOpen) {
            return new QuotaResult(true, limit, 0L, limit, ttl);
        }
        return new QuotaResult(false, limit, limit, 0L, ttl);
    }

    private static long toLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        return value == null ? 0L : Long.parseLong(String.valueOf(value));
    }
}
