package org.hrf.gateway.core.config;

import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.spi.AppCredential;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Fully resolved runtime settings merged from configuration properties and
 * environment keys. Immutable after being published through SettingsHolder.
 */
public class GatewaySettings {

    private String mode = "standalone";
    private boolean authEnabled;
    private long clockSkewSeconds = 300L;
    private long nonceTtlSeconds = 600L;
    private String encryptionKey = "";
    private String stateFile = "";
    private long credentialCacheSeconds = 60L;
    private int secretMinLength = 16;
    private LimitConfig defaults = new LimitConfig();
    private AdminSettings admin = new AdminSettings();
    private RedisSettings redis = new RedisSettings();
    private Set<String> blacklistIps = Collections.emptySet();
    private Set<String> blacklistApps = Collections.emptySet();
    private Set<String> whitelistIps = Collections.emptySet();
    private Set<String> whitelistApps = Collections.emptySet();
    private long configRefreshIntervalMs;
    private String configVersion = "";
    private long maxBodyBytes = 1048576L;
    private Map<String, ApiRuleConfig> apiRules = new LinkedHashMap<String, ApiRuleConfig>();
    private Map<String, LimitConfig> appRules = new LinkedHashMap<String, LimitConfig>();
    private Map<String, Map<String, LimitConfig>> appApiRules = new LinkedHashMap<String, Map<String, LimitConfig>>();
    private Map<String, AppCredential> credentials = new LinkedHashMap<String, AppCredential>();

    public boolean isDistributed() {
        return "distributed".equalsIgnoreCase(mode);
    }

    public ApiRuleConfig apiRule(String apiName) {
        return apiRules.get(apiName);
    }

    public LimitConfig appRule(String appId) {
        return appId == null ? null : appRules.get(appId);
    }

    public LimitConfig appApiRule(String appId, String apiName) {
        if (appId == null || apiName == null) {
            return null;
        }
        Map<String, LimitConfig> byApi = appApiRules.get(appId);
        return byApi == null ? null : byApi.get(apiName);
    }

    /** Resolve effective limits: defaults -> app -> api -> app+api (nearest overrides). */
    public LimitConfig resolveLimits(ApiDefinition definition, String appId) {
        LimitConfig effective = defaults.copy();
        effective.mergeFrom(appRule(appId));
        ApiRuleConfig rule = definition == null ? null : apiRules.get(definition.getApiName());
        if (rule != null) {
            effective.mergeFrom(rule.getLimits());
        } else if (definition != null) {
            LimitConfig fromDef = new LimitConfig();
            fromDef.setQps(definition.getQps());
            fromDef.setBurst(definition.getBurst());
            fromDef.setDailyQuota(definition.getDailyQuota());
            fromDef.setMonthlyQuota(definition.getMonthlyQuota());
            fromDef.setMaxConcurrency(definition.getMaxConcurrency());
            fromDef.setTimeoutMs(definition.getTimeoutMs());
            fromDef.setWaitTimeoutMs(definition.getWaitTimeoutMs());
            fromDef.setConcurrencyKey(definition.getConcurrencyKey());
            effective.mergeFrom(fromDef);
        }
        if (definition != null) {
            effective.mergeFrom(appApiRule(appId, definition.getApiName()));
        }
        return effective;
    }

    public boolean isWhitelisted(String appId, String clientIp) {
        return (appId != null && whitelistApps.contains(appId)) || (clientIp != null && whitelistIps.contains(clientIp));
    }

    public static String dailyKeySuffix(LocalDate date) {
        return String.format("%04d%02d%02d", date.getYear(), date.getMonthValue(), date.getDayOfMonth());
    }

    public static String monthlyKeySuffix(LocalDate date) {
        return String.format("%04d%02d", date.getYear(), date.getMonthValue());
    }

    public static long secondsUntilEndOfDay(LocalDateTime now) {
        LocalDateTime end = now.toLocalDate().plusDays(1).atStartOfDay();
        long seconds = java.time.Duration.between(now, end).getSeconds();
        return Math.max(1L, seconds);
    }

    public static long secondsUntilEndOfMonth(LocalDateTime now) {
        LocalDateTime end = now.toLocalDate().withDayOfMonth(1).plusMonths(1).atStartOfDay();
        long seconds = java.time.Duration.between(now, end).getSeconds();
        return Math.max(1L, seconds);
    }

    public static LocalDateTime nowAt(ZoneId zone) {
        return LocalDateTime.now(zone == null ? ZoneId.systemDefault() : zone);
    }

    public String getMode() {
        return mode;
    }

    public void setMode(String mode) {
        this.mode = mode == null ? "standalone" : mode;
    }

    public boolean isAuthEnabled() {
        return authEnabled;
    }

    public void setAuthEnabled(boolean authEnabled) {
        this.authEnabled = authEnabled;
    }

    public long getClockSkewSeconds() {
        return clockSkewSeconds;
    }

    public void setClockSkewSeconds(long clockSkewSeconds) {
        this.clockSkewSeconds = clockSkewSeconds;
    }

    public long getNonceTtlSeconds() {
        return nonceTtlSeconds;
    }

    public void setNonceTtlSeconds(long nonceTtlSeconds) {
        this.nonceTtlSeconds = nonceTtlSeconds;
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
        this.stateFile = stateFile == null ? "" : stateFile;
    }

    public String getCredentialStateFile() {
        return stateFile;
    }

    public void setCredentialStateFile(String stateFile) {
        setStateFile(stateFile);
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

    public LimitConfig getDefaults() {
        return defaults;
    }

    public void setDefaults(LimitConfig defaults) {
        this.defaults = defaults;
    }

    public AdminSettings getAdmin() {
        return admin;
    }

    public void setAdmin(AdminSettings admin) {
        this.admin = admin;
    }

    public RedisSettings getRedis() {
        return redis;
    }

    public void setRedis(RedisSettings redis) {
        this.redis = redis;
    }

    public Set<String> getBlacklistIps() {
        return blacklistIps;
    }

    public void setBlacklistIps(Set<String> blacklistIps) {
        this.blacklistIps = blacklistIps == null ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<String>(blacklistIps));
    }

    public Set<String> getBlacklistApps() {
        return blacklistApps;
    }

    public void setBlacklistApps(Set<String> blacklistApps) {
        this.blacklistApps = blacklistApps == null ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<String>(blacklistApps));
    }

    public Set<String> getWhitelistIps() {
        return whitelistIps;
    }

    public void setWhitelistIps(Set<String> whitelistIps) {
        this.whitelistIps = whitelistIps == null ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<String>(whitelistIps));
    }

    public Set<String> getWhitelistApps() {
        return whitelistApps;
    }

    public void setWhitelistApps(Set<String> whitelistApps) {
        this.whitelistApps = whitelistApps == null ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<String>(whitelistApps));
    }

    public long getConfigRefreshIntervalMs() {
        return configRefreshIntervalMs;
    }

    public void setConfigRefreshIntervalMs(long configRefreshIntervalMs) {
        this.configRefreshIntervalMs = configRefreshIntervalMs;
    }

    public String getConfigVersion() {
        return configVersion;
    }

    public void setConfigVersion(String configVersion) {
        this.configVersion = configVersion == null ? "" : configVersion;
    }

    public long getMaxBodyBytes() {
        return maxBodyBytes;
    }

    public void setMaxBodyBytes(long maxBodyBytes) {
        this.maxBodyBytes = maxBodyBytes;
    }

    public Map<String, ApiRuleConfig> getApiRules() {
        return apiRules;
    }

    public void setApiRules(Map<String, ApiRuleConfig> apiRules) {
        this.apiRules = apiRules == null ? new LinkedHashMap<String, ApiRuleConfig>() : apiRules;
    }

    public Map<String, LimitConfig> getAppRules() {
        return appRules;
    }

    public void setAppRules(Map<String, LimitConfig> appRules) {
        this.appRules = appRules == null ? new LinkedHashMap<String, LimitConfig>() : appRules;
    }

    public Map<String, Map<String, LimitConfig>> getAppApiRules() {
        return appApiRules;
    }

    public void setAppApiRules(Map<String, Map<String, LimitConfig>> appApiRules) {
        this.appApiRules = appApiRules == null ? new LinkedHashMap<String, Map<String, LimitConfig>>() : appApiRules;
    }

    public Map<String, AppCredential> getCredentials() {
        return credentials;
    }

    public void setCredentials(Map<String, AppCredential> credentials) {
        this.credentials = credentials == null ? new LinkedHashMap<String, AppCredential>() : credentials;
    }
}
