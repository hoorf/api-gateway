package org.hrf.gateway.core.config;

/**
 * Resolved Redis connection / lease settings.
 */
public class RedisSettings {

    private String host = "127.0.0.1";
    private int port = 6379;
    private String password = "";
    private int database = 0;
    private int timeoutMs = 2000;
    private String keyPrefix = "gw:";
    private boolean failOpen = true;
    private long leaseTtlMs = 30000L;
    private long heartbeatIntervalMs = 10000L;

    public String getHost() {
        return host;
    }

    public void setHost(String host) {
        this.host = host;
    }

    public int getPort() {
        return port;
    }

    public void setPort(int port) {
        this.port = port;
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public int getDatabase() {
        return database;
    }

    public void setDatabase(int database) {
        this.database = database;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = keyPrefix == null || keyPrefix.isEmpty() ? "gw:" : keyPrefix;
    }

    public boolean isFailOpen() {
        return failOpen;
    }

    public void setFailOpen(boolean failOpen) {
        this.failOpen = failOpen;
    }

    public long getLeaseTtlMs() {
        return leaseTtlMs;
    }

    public void setLeaseTtlMs(long leaseTtlMs) {
        this.leaseTtlMs = leaseTtlMs;
    }

    public long getHeartbeatIntervalMs() {
        return heartbeatIntervalMs;
    }

    public void setHeartbeatIntervalMs(long heartbeatIntervalMs) {
        this.heartbeatIntervalMs = heartbeatIntervalMs;
    }
}
