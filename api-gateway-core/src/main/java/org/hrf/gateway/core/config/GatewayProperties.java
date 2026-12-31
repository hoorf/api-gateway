package org.hrf.gateway.core.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Spring Boot configuration properties (prefix {@code gateway}). Dynamic
 * per-API / per-app rules are read directly from the {@code Environment} by
 * {@link RuleConfigLoader} so that API names containing dots keep working.
 */
@ConfigurationProperties(prefix = "gateway")
public class GatewayProperties {

    private boolean enabled = true;
    private String mode = "standalone";
    private String servletMapping = "/api";
    private String adminServletMapping = "/gateway-admin/*";

    private Auth auth = new Auth();
    private Defaults defaults = new Defaults();
    private Admin admin = new Admin();
    private Redis redis = new Redis();
    private Blacklist blacklist = new Blacklist();
    private Whitelist whitelist = new Whitelist();
    private Config config = new Config();
    private Http http = new Http();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode;
    }

    public String getServletMapping() {
        return servletMapping;
    }

    public void setServletMapping(String servletMapping) {
        this.servletMapping = servletMapping;
    }

    public String getAdminServletMapping() {
        return adminServletMapping;
    }

    public void setAdminServletMapping(String adminServletMapping) {
        this.adminServletMapping = adminServletMapping;
    }

    public Auth getAuth() {
        return auth;
    }

    public void setAuth(Auth auth) {
        this.auth = auth;
    }

    public Defaults getDefaults() {
        return defaults;
    }

    public void setDefaults(Defaults defaults) {
        this.defaults = defaults;
    }

    public Admin getAdmin() {
        return admin;
    }

    public void setAdmin(Admin admin) {
        this.admin = admin;
    }

    public Redis getRedis() {
        return redis;
    }

    public void setRedis(Redis redis) {
        this.redis = redis;
    }

    public Blacklist getBlacklist() {
        return blacklist;
    }

    public void setBlacklist(Blacklist blacklist) {
        this.blacklist = blacklist;
    }

    public Whitelist getWhitelist() {
        return whitelist;
    }

    public void setWhitelist(Whitelist whitelist) {
        this.whitelist = whitelist;
    }

    public Config getConfig() {
        return config;
    }

    public void setConfig(Config config) {
        this.config = config;
    }

    public Http getHttp() {
        return http;
    }

    public void setHttp(Http http) {
        this.http = http;
    }

    public static class Auth {
        private boolean enabled = false;
        private String clockSkew = "300s";
        private String nonceTtl = "600s";
        private String encryptionKey = "";
        private String stateFile = "";
        private long credentialCacheSeconds = 60L;
        private int secretMinLength = 16;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getClockSkew() {
            return clockSkew;
        }

        public void setClockSkew(String clockSkew) {
            this.clockSkew = clockSkew;
        }

        public String getNonceTtl() {
            return nonceTtl;
        }

        public void setNonceTtl(String nonceTtl) {
            this.nonceTtl = nonceTtl;
        }

        public String getEncryptionKey() {
            return encryptionKey;
        }

        public void setEncryptionKey(String encryptionKey) {
            this.encryptionKey = encryptionKey;
        }

        public String getStateFile() {
            return stateFile;
        }

        public void setStateFile(String stateFile) {
            this.stateFile = stateFile;
        }

        public long getCredentialCacheSeconds() {
            return credentialCacheSeconds;
        }

        public void setCredentialCacheSeconds(long credentialCacheSeconds) {
            this.credentialCacheSeconds = credentialCacheSeconds;
        }

        public int getSecretMinLength() {
            return secretMinLength;
        }

        public void setSecretMinLength(int secretMinLength) {
            this.secretMinLength = secretMinLength;
        }
    }

    public static class Defaults {
        private Long qps;
        private Long burst;
        private Long dailyQuota;
        private Long monthlyQuota;
        private Integer maxConcurrency;
        private String concurrencyKey = "api";
        private String timeout = "3000ms";
        private String waitTimeout = "0ms";

        public Long getQps() {
            return qps;
        }

        public void setQps(Long qps) {
            this.qps = qps;
        }

        public Long getBurst() {
            return burst;
        }

        public void setBurst(Long burst) {
            this.burst = burst;
        }

        public Long getDailyQuota() {
            return dailyQuota;
        }

        public void setDailyQuota(Long dailyQuota) {
            this.dailyQuota = dailyQuota;
        }

        public Long getMonthlyQuota() {
            return monthlyQuota;
        }

        public void setMonthlyQuota(Long monthlyQuota) {
            this.monthlyQuota = monthlyQuota;
        }

        public Integer getMaxConcurrency() {
            return maxConcurrency;
        }

        public void setMaxConcurrency(Integer maxConcurrency) {
            this.maxConcurrency = maxConcurrency;
        }

        public String getConcurrencyKey() {
            return concurrencyKey;
        }

        public void setConcurrencyKey(String concurrencyKey) {
            this.concurrencyKey = concurrencyKey;
        }

        public String getTimeout() {
            return timeout;
        }

        public void setTimeout(String timeout) {
            this.timeout = timeout;
        }

        public String getWaitTimeout() {
            return waitTimeout;
        }

        public void setWaitTimeout(String waitTimeout) {
            this.waitTimeout = waitTimeout;
        }
    }

    public static class Admin {
        private boolean enabled = false;
        private String token = "";
        private List<String> ipAllowlist = new ArrayList<String>();

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getToken() {
            return token;
        }

        public void setToken(String token) {
            this.token = token;
        }

        public List<String> getIpAllowlist() {
            return ipAllowlist;
        }

        public void setIpAllowlist(List<String> ipAllowlist) {
            this.ipAllowlist = ipAllowlist;
        }
    }

    public static class Redis {
        private String host = "127.0.0.1";
        private int port = 6379;
        private String password = "";
        private int database = 0;
        private String timeout = "2000ms";
        private String keyPrefix = "gw:";
        private boolean failOpen = true;
        private String leaseTtl = "30s";
        private String heartbeatInterval = "10s";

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

        public String getTimeout() {
            return timeout;
        }

        public void setTimeout(String timeout) {
            this.timeout = timeout;
        }

        public String getKeyPrefix() {
            return keyPrefix;
        }

        public void setKeyPrefix(String keyPrefix) {
            this.keyPrefix = keyPrefix;
        }

        public boolean isFailOpen() {
            return failOpen;
        }

        public void setFailOpen(boolean failOpen) {
            this.failOpen = failOpen;
        }

        public String getLeaseTtl() {
            return leaseTtl;
        }

        public void setLeaseTtl(String leaseTtl) {
            this.leaseTtl = leaseTtl;
        }

        public String getHeartbeatInterval() {
            return heartbeatInterval;
        }

        public void setHeartbeatInterval(String heartbeatInterval) {
            this.heartbeatInterval = heartbeatInterval;
        }
    }

    public static class Blacklist {
        private List<String> ips = new ArrayList<String>();
        private List<String> apps = new ArrayList<String>();

        public List<String> getIps() {
            return ips;
        }

        public void setIps(List<String> ips) {
            this.ips = ips;
        }

        public List<String> getApps() {
            return apps;
        }

        public void setApps(List<String> apps) {
            this.apps = apps;
        }
    }

    public static class Whitelist {
        private List<String> ips = new ArrayList<String>();
        private List<String> apps = new ArrayList<String>();

        public List<String> getIps() {
            return ips;
        }

        public void setIps(List<String> ips) {
            this.ips = ips;
        }

        public List<String> getApps() {
            return apps;
        }

        public void setApps(List<String> apps) {
            this.apps = apps;
        }
    }

    public static class Config {
        private String refreshInterval = "0ms";
        private String version = "";

        public String getRefreshInterval() {
            return refreshInterval;
        }

        public void setRefreshInterval(String refreshInterval) {
            this.refreshInterval = refreshInterval;
        }

        public String getVersion() {
            return version;
        }

        public void setVersion(String version) {
            this.version = version;
        }
    }

    public static class Http {
        private long maxBodyBytes = 1048576L;

        public long getMaxBodyBytes() {
            return maxBodyBytes;
        }

        public void setMaxBodyBytes(long maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
        }
    }
}
