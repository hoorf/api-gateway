package org.hrf.gateway.core.redis;

import org.hrf.gateway.core.config.RedisSettings;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.io.Closeable;
import java.util.List;

/**
 * Thin wrapper around JedisPool. Construction is lazy: no connection is made
 * until a command is executed, so standalone mode never touches Redis.
 */
public class RedisClient implements Closeable {

    public interface Callback<T> {
        T execute(Jedis jedis);
    }

    private final RedisSettings settings;
    private final JedisPool pool;
    private final String keyPrefix;

    public RedisClient(RedisSettings settings) {
        this.settings = settings;
        this.keyPrefix = settings.getKeyPrefix() == null || settings.getKeyPrefix().isEmpty()
                ? "gw:" : settings.getKeyPrefix();
        JedisPoolConfig config = new JedisPoolConfig();
        config.setMaxTotal(256);
        config.setMaxIdle(64);
        config.setMinIdle(0);
        config.setTestOnBorrow(false);
        config.setBlockWhenExhausted(true);
        config.setMaxWaitMillis(Math.max(200L, settings.getTimeoutMs()));
        String password = settings.getPassword();
        if (password != null && !password.isEmpty()) {
            this.pool = new JedisPool(config, settings.getHost(), settings.getPort(), settings.getTimeoutMs(),
                    password, settings.getDatabase());
        } else {
            this.pool = new JedisPool(config, settings.getHost(), settings.getPort(), settings.getTimeoutMs());
        }
    }

    public String key(String suffix) {
        return keyPrefix + suffix;
    }

    public <T> T execute(Callback<T> callback) {
        try (Jedis jedis = pool.getResource()) {
            return callback.execute(jedis);
        }
    }

    public Object eval(String script, List<String> keys, List<String> args) {
        return execute(new Callback<Object>() {
            @Override
            public Object execute(Jedis jedis) {
                return jedis.eval(script, keys, args);
            }
        });
    }

    public boolean setIfAbsent(String key, String value, long ttlMillis) {
        final String script = "if redis.call('SET', KEYS[1], ARGV[1], 'NX', 'PX', ARGV[2]) then return 1 else return 0 end";
        List<String> keys = java.util.Collections.singletonList(key);
        List<String> args = java.util.Arrays.asList(value, String.valueOf(Math.max(1L, ttlMillis)));
        Object result = eval(script, keys, args);
        return result instanceof Long && ((Long) result) == 1L;
    }

    public RedisSettings getSettings() {
        return settings;
    }

    @Override
    public void close() {
        pool.close();
    }
}
