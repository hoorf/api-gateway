package org.hrf.gateway.core.config;

import org.hrf.gateway.core.auth.AesGcmCipher;
import org.hrf.gateway.model.AuthMode;
import org.hrf.gateway.model.InvokeType;
import org.hrf.gateway.model.ParamRule;
import org.hrf.gateway.spi.AppCredential;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.Environment;
import org.springframework.core.env.PropertySource;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Translates {@link GatewayProperties} plus dynamic environment keys into an
 * immutable {@link GatewaySettings} snapshot.
 *
 * <p>Dynamic key formats:</p>
 * <pre>
 * gateway.apis.&lt;apiName&gt;.qps / burst / daily-quota / monthly-quota / max-concurrency
 * gateway.apis.&lt;apiName&gt;.auth = required | optional | none
 * gateway.apis.&lt;apiName&gt;.params.&lt;name&gt;.required / type / pattern / min-length / max-length / min / max / allowed-values
 * gateway.apps.&lt;appId&gt;.qps / burst / daily-quota / monthly-quota / max-concurrency
 * gateway.app-apis.&lt;appId&gt;.&lt;apiName&gt;.qps ...
 * gateway.auth.apps.&lt;appId&gt;.secret | secret-encrypted | enabled | allowed-apis | expires-at
 * </pre>
 */
public class RuleConfigLoader {

    private static final String API_PREFIX = "gateway.apis.";
    private static final String APP_PREFIX = "gateway.apps.";
    private static final String APP_API_PREFIX = "gateway.app-apis.";
    private static final String CREDENTIAL_PREFIX = "gateway.auth.apps.";

    private final Environment environment;
    private final GatewayProperties properties;

    public RuleConfigLoader(Environment environment, GatewayProperties properties) {
        this.environment = environment;
        this.properties = properties;
    }

    public GatewaySettings load() {
        return load(Collections.<String>emptySet());
    }

    public GatewaySettings load(Collection<String> knownApiNames) {
        GatewaySettings settings = new GatewaySettings();
        Set<String> keys = collectKeys();

        settings.setMode(properties.getMode());
        GatewayProperties.Auth auth = properties.getAuth();
        settings.setAuthEnabled(auth.isEnabled());
        settings.setClockSkewSeconds(parseDurationMs(auth.getClockSkew(), 1000L, "gateway.auth.clock-skew") / 1000L);
        settings.setNonceTtlSeconds(parseDurationMs(auth.getNonceTtl(), 1000L, "gateway.auth.nonce-ttl") / 1000L);
        settings.setEncryptionKey(auth.getEncryptionKey() == null ? "" : auth.getEncryptionKey());
        settings.setStateFile(auth.getStateFile() == null ? "" : auth.getStateFile());
        if (auth.getCredentialCacheSeconds() < 0L) {
            throw new IllegalArgumentException("gateway.auth.credential-cache-seconds must not be negative");
        }
        settings.setCredentialCacheSeconds(auth.getCredentialCacheSeconds());
        if (auth.getSecretMinLength() < 8 || auth.getSecretMinLength() > 256) {
            throw new IllegalArgumentException("gateway.auth.secret-min-length must be between 8 and 256");
        }
        settings.setSecretMinLength(auth.getSecretMinLength());

        GatewaySettings resolvedDefaults = new GatewaySettings();
        resolvedDefaults.setDefaults(toLimitConfig(properties.getDefaults()));
        settings.setDefaults(resolvedDefaults.getDefaults());

        AdminSettings admin = new AdminSettings();
        admin.setEnabled(properties.getAdmin().isEnabled());
        admin.setToken(properties.getAdmin().getToken());
        admin.setIpAllowlist(toSet(properties.getAdmin().getIpAllowlist()));
        settings.setAdmin(admin);

        RedisSettings redis = new RedisSettings();
        GatewayProperties.Redis rp = properties.getRedis();
        redis.setHost(rp.getHost());
        redis.setPort(rp.getPort());
        redis.setPassword(rp.getPassword() == null ? "" : rp.getPassword());
        redis.setDatabase(rp.getDatabase());
        redis.setTimeoutMs((int) parseDurationMs(rp.getTimeout(), 1L, "gateway.redis.timeout"));
        redis.setKeyPrefix(rp.getKeyPrefix());
        redis.setFailOpen(rp.isFailOpen());
        redis.setLeaseTtlMs(parseDurationMs(rp.getLeaseTtl(), 1000L, "gateway.redis.lease-ttl"));
        redis.setHeartbeatIntervalMs(parseDurationMs(rp.getHeartbeatInterval(), 1000L, "gateway.redis.heartbeat-interval"));
        settings.setRedis(redis);

        settings.setBlacklistIps(toSet(properties.getBlacklist().getIps()));
        settings.setBlacklistApps(toSet(properties.getBlacklist().getApps()));
        settings.setWhitelistIps(toSet(properties.getWhitelist().getIps()));
        settings.setWhitelistApps(toSet(properties.getWhitelist().getApps()));
        settings.setConfigRefreshIntervalMs(parseDurationMs(properties.getConfig().getRefreshInterval(), 1L,
                "gateway.config.refresh-interval"));
        settings.setConfigVersion(properties.getConfig().getVersion() == null ? "" : properties.getConfig().getVersion());
        long maxBodyBytes = properties.getHttp() == null ? 1048576L : properties.getHttp().getMaxBodyBytes();
        if (maxBodyBytes <= 0L) {
            throw new IllegalArgumentException("gateway.http.max-body-bytes must be positive");
        }
        settings.setMaxBodyBytes(maxBodyBytes);

        Set<String> apiNames = new LinkedHashSet<String>();
        if (knownApiNames != null) {
            apiNames.addAll(knownApiNames);
        }
        Map<String, Map<String, String>> apiProps = new LinkedHashMap<String, Map<String, String>>();
        Map<String, Map<String, Map<String, String>>> paramProps = new LinkedHashMap<String, Map<String, Map<String, String>>>();
        Map<String, Map<String, String>> appProps = new LinkedHashMap<String, Map<String, String>>();
        Map<String, Map<String, String>> credentialProps = new LinkedHashMap<String, Map<String, String>>();
        Map<String, Map<String, String>> appApiRaw = new LinkedHashMap<String, Map<String, String>>();

        for (String key : keys) {
            String value = environment.getProperty(key);
            if (value == null) {
                continue;
            }
            if (key.startsWith(API_PREFIX)) {
                parseApiKey(key.substring(API_PREFIX.length()), value, apiNames, apiProps, paramProps);
            } else if (key.startsWith(APP_API_PREFIX)) {
                String rest = key.substring(APP_API_PREFIX.length());
                int lastDot = rest.lastIndexOf('.');
                if (lastDot > 0) {
                    String namePart = rest.substring(0, lastDot);
                    Map<String, String> fieldMap = appApiRaw.get(namePart);
                    if (fieldMap == null) {
                        fieldMap = new LinkedHashMap<String, String>();
                        appApiRaw.put(namePart, fieldMap);
                    }
                    fieldMap.put(normalizeField(rest.substring(lastDot + 1)), value);
                }
            } else if (key.startsWith(APP_PREFIX)) {
                collect(appProps, key.substring(APP_PREFIX.length()), value);
            } else if (key.startsWith(CREDENTIAL_PREFIX)) {
                collect(credentialProps, key.substring(CREDENTIAL_PREFIX.length()), value);
            }
        }

        // Build API rules
        for (String apiName : apiNames) {
            ApiRuleConfig rule = new ApiRuleConfig(apiName);
            Map<String, String> props = apiProps.get(apiName);
            if (props != null) {
                applyApiProps(rule, props);
            }
            Map<String, Map<String, String>> pMap = paramProps.get(apiName);
            if (pMap != null) {
                for (Map.Entry<String, Map<String, String>> e : pMap.entrySet()) {
                    rule.getParamRules().put(e.getKey(), toParamRule(e.getValue()));
                }
            }
            settings.getApiRules().put(apiName, rule);
        }

        // Credentials
        for (Map.Entry<String, Map<String, String>> e : credentialProps.entrySet()) {
            AppCredential credential = toCredential(e.getKey(), e.getValue(), settings.getEncryptionKey());
            if (credential != null) {
                settings.getCredentials().put(credential.getAppId(), credential);
            }
        }

        // Per-app rules
        for (Map.Entry<String, Map<String, String>> e : appProps.entrySet()) {
            LimitConfig limits = toLimitConfig(e.getValue());
            if (!isEmpty(limits)) {
                settings.getAppRules().put(e.getKey(), limits);
            }
        }

        // App+API rules: appId + apiName (apiName may contain dots, matched against known api names)
        for (Map.Entry<String, Map<String, String>> e : appApiRaw.entrySet()) {
            String remaining = e.getKey();
            String matchedApi = null;
            for (String apiName : apiNames) {
                if (remaining.endsWith("." + apiName)) {
                    if (matchedApi == null || apiName.length() > matchedApi.length()) {
                        matchedApi = apiName;
                    }
                }
            }
            if (matchedApi == null) {
                continue;
            }
            String appId = remaining.substring(0, remaining.length() - matchedApi.length() - 1);
            if (appId.isEmpty()) {
                continue;
            }
            Map<String, String> fieldMap = e.getValue();
            Map<String, LimitConfig> byApi = settings.getAppApiRules().get(appId);
            if (byApi == null) {
                byApi = new LinkedHashMap<String, LimitConfig>();
                settings.getAppApiRules().put(appId, byApi);
            }
            LimitConfig limits = byApi.get(matchedApi);
            if (limits == null) {
                limits = new LimitConfig();
                byApi.put(matchedApi, limits);
            }
            for (Map.Entry<String, String> field : fieldMap.entrySet()) {
                applyLimitField(limits, field.getKey(), field.getValue(),
                        "gateway.app-apis." + remaining);
            }
        }
        return settings;
    }

    private void parseApiKey(String rest, String value, Set<String> apiNames,
                             Map<String, Map<String, String>> apiProps,
                             Map<String, Map<String, Map<String, String>>> paramProps) {
        int paramsIdx = rest.indexOf(".params.");
        if (paramsIdx > 0) {
            String apiName = rest.substring(0, paramsIdx);
            String paramRest = rest.substring(paramsIdx + ".params.".length());
            int lastDot = paramRest.lastIndexOf('.');
            if (lastDot <= 0) {
                return;
            }
            String paramName = paramRest.substring(0, lastDot);
            String field = normalizeField(paramRest.substring(lastDot + 1));
            apiNames.add(apiName);
            Map<String, Map<String, String>> pMap = paramProps.get(apiName);
            if (pMap == null) {
                pMap = new LinkedHashMap<String, Map<String, String>>();
                paramProps.put(apiName, pMap);
            }
            Map<String, String> fields = pMap.get(paramName);
            if (fields == null) {
                fields = new LinkedHashMap<String, String>();
                pMap.put(paramName, fields);
            }
            fields.put(field, value);
            return;
        }
        int lastDot = rest.lastIndexOf('.');
        if (lastDot <= 0) {
            return;
        }
        String apiName = rest.substring(0, lastDot);
        String field = normalizeField(rest.substring(lastDot + 1));
        apiNames.add(apiName);
        Map<String, String> map = apiProps.get(apiName);
        if (map == null) {
            map = new LinkedHashMap<String, String>();
            apiProps.put(apiName, map);
        }
        map.put(field, value);
    }

    private void collect(Map<String, Map<String, String>> target, String rest, String value) {
        int lastDot = rest.lastIndexOf('.');
        if (lastDot <= 0) {
            return;
        }
        String name = rest.substring(0, lastDot);
        String field = normalizeField(rest.substring(lastDot + 1));
        Map<String, String> map = target.get(name);
        if (map == null) {
            map = new LinkedHashMap<String, String>();
            target.put(name, map);
        }
        map.put(field, value);
    }

    /** Normalises indexed list keys like {@code allowed-apis[0]} to {@code allowed-apis}. */
    private static String normalizeField(String field) {
        int bracket = field.indexOf('[');
        if (bracket > 0 && field.endsWith("]")) {
            return field.substring(0, bracket);
        }
        return field;
    }

    private void applyApiProps(ApiRuleConfig rule, Map<String, String> props) {
        String auth = props.get("auth");
        if (auth != null && !auth.trim().isEmpty()) {
            String v = auth.trim().toLowerCase();
            if ("required".equals(v) || "true".equals(v)) {
                rule.setAuthMode(AuthMode.REQUIRED);
            } else if ("optional".equals(v)) {
                rule.setAuthMode(AuthMode.OPTIONAL);
            } else if ("none".equals(v) || "false".equals(v)) {
                rule.setAuthMode(AuthMode.NONE);
            } else {
                throw new IllegalArgumentException("Invalid gateway.apis." + rule.getApiName() + ".auth: " + auth);
            }
        }
        for (Map.Entry<String, String> e : props.entrySet()) {
            String field = e.getKey();
            String value = e.getValue();
            String prefix = "gateway.apis." + rule.getApiName() + ".";
            if ("auth".equals(field)) {
                continue;
            }
            if ("invoke-type".equals(field)) {
                String v = value.trim().toLowerCase();
                if ("remote".equals(v) || "remote-http".equals(v) || "http".equals(v)) {
                    rule.setInvokeType(InvokeType.REMOTE_HTTP);
                } else if ("local".equals(v)) {
                    rule.setInvokeType(InvokeType.LOCAL);
                } else {
                    throw new IllegalArgumentException("Invalid " + prefix + "invoke-type: " + value);
                }
            } else if ("remote-url".equals(field) || "remote-urls".equals(field)) {
                for (String url : value.split(",")) {
                    String trimmed = url.trim();
                    if (!trimmed.isEmpty() && !rule.getRemoteUrls().contains(trimmed)) {
                        rule.getRemoteUrls().add(trimmed);
                    }
                }
            } else if ("remote-method".equals(field)) {
                rule.setRemoteMethod(value.trim().toUpperCase());
            } else if ("remote-retries".equals(field)) {
                rule.setRemoteRetries(parseInt(value, prefix + field));
            } else if ("remote-connect-timeout".equals(field) || "remote-connect-timeout-ms".equals(field)) {
                rule.setRemoteConnectTimeoutMs(parseDurationMs(value, 1L, prefix + field));
            } else if ("remote-read-timeout".equals(field) || "remote-read-timeout-ms".equals(field)) {
                rule.setRemoteReadTimeoutMs(parseDurationMs(value, 1L, prefix + field));
            } else if ("circuit-breaker-failures".equals(field)) {
                rule.setCircuitBreakerFailures(parseInt(value, prefix + field));
            } else if ("circuit-breaker-reset".equals(field) || "circuit-breaker-reset-ms".equals(field)) {
                rule.setCircuitBreakerResetMs(parseDurationMs(value, 1L, prefix + field));
            } else if ("timeout".equals(field) || "timeout-ms".equals(field)) {
                rule.getLimits().setTimeoutMs(parseDurationMs(value, 1L, prefix + field));
            } else if ("wait-timeout".equals(field) || "wait-timeout-ms".equals(field)) {
                rule.getLimits().setWaitTimeoutMs(parseDurationMs(value, 1L, prefix + field));
            } else {
                applyLimitField(rule.getLimits(), field, value, prefix + field);
            }
        }
    }

    private void applyLimitField(LimitConfig limits, String field, String value, String fullKey) {
        if ("qps".equals(field)) {
            limits.setQps(parseLong(value, fullKey));
        } else if ("burst".equals(field)) {
            limits.setBurst(parseLong(value, fullKey));
        } else if ("daily-quota".equals(field)) {
            limits.setDailyQuota(parseLong(value, fullKey));
        } else if ("monthly-quota".equals(field)) {
            limits.setMonthlyQuota(parseLong(value, fullKey));
        } else if ("max-concurrency".equals(field)) {
            limits.setMaxConcurrency(parseInt(value, fullKey));
        } else if ("concurrency-key".equals(field)) {
            limits.setConcurrencyKey(value.trim());
        }
    }

    private AppCredential toCredential(String appId, Map<String, String> props, String encryptionKey) {
        String secret = props.get("secret");
        String encrypted = props.get("secret-encrypted");
        if ((secret == null || secret.isEmpty()) && encrypted != null && !encrypted.isEmpty()) {
            secret = AesGcmCipher.decrypt(encrypted, encryptionKey);
        }
        if (secret == null || secret.isEmpty()) {
            return null;
        }
        boolean enabled = props.get("enabled") == null || Boolean.parseBoolean(props.get("enabled"));
        Set<String> allowed = new LinkedHashSet<String>();
        String allowedRaw = props.get("allowed-apis");
        if (allowedRaw != null) {
            for (String a : allowedRaw.split(",")) {
                String trimmed = a.trim();
                if (!trimmed.isEmpty()) {
                    allowed.add(trimmed);
                }
            }
        }
        long expiresAt = 0L;
        String expiresRaw = props.get("expires-at");
        if (expiresRaw != null && !expiresRaw.trim().isEmpty()) {
            expiresAt = parseLong(expiresRaw, "gateway.auth.apps." + appId + ".expires-at");
        }
        return new AppCredential(appId, secret, enabled, allowed, expiresAt);
    }

    private ParamRule toParamRule(Map<String, String> props) {
        ParamRule rule = new ParamRule();
        for (Map.Entry<String, String> e : props.entrySet()) {
            String field = e.getKey();
            String value = e.getValue();
            if ("required".equals(field)) {
                rule.setRequired(Boolean.parseBoolean(value.trim()));
            } else if ("type".equals(field)) {
                rule.setType(value.trim().toLowerCase());
            } else if ("pattern".equals(field)) {
                rule.setPattern(value);
            } else if ("min-length".equals(field)) {
                rule.setMinLength(parseInt(value, field));
            } else if ("max-length".equals(field)) {
                rule.setMaxLength(parseInt(value, field));
            } else if ("min".equals(field)) {
                rule.setMin(Double.parseDouble(value.trim()));
            } else if ("max".equals(field)) {
                rule.setMax(Double.parseDouble(value.trim()));
            } else if ("allowed-values".equals(field) || "enum".equals(field)) {
                Set<String> values = new LinkedHashSet<String>();
                for (String v : value.split(",")) {
                    values.add(v.trim());
                }
                rule.setAllowedValues(values);
            }
        }
        return rule;
    }

    private LimitConfig toLimitConfig(GatewayProperties.Defaults d) {
        LimitConfig limits = new LimitConfig();
        limits.setQps(d.getQps());
        limits.setBurst(d.getBurst());
        limits.setDailyQuota(d.getDailyQuota());
        limits.setMonthlyQuota(d.getMonthlyQuota());
        limits.setMaxConcurrency(d.getMaxConcurrency());
        limits.setConcurrencyKey(d.getConcurrencyKey());
        limits.setTimeoutMs(parseDurationMs(d.getTimeout(), 1L, "gateway.defaults.timeout"));
        limits.setWaitTimeoutMs(parseDurationMs(d.getWaitTimeout(), 1L, "gateway.defaults.wait-timeout"));
        return limits;
    }

    private LimitConfig toLimitConfig(Map<String, String> props) {
        LimitConfig limits = new LimitConfig();
        for (Map.Entry<String, String> e : props.entrySet()) {
            applyLimitField(limits, e.getKey(), e.getValue(), "gateway rule " + e.getKey());
        }
        return limits;
    }

    private static boolean isEmpty(LimitConfig limits) {
        return limits.getQps() == null && limits.getBurst() == null && limits.getDailyQuota() == null
                && limits.getMonthlyQuota() == null && limits.getMaxConcurrency() == null;
    }

    private Set<String> collectKeys() {
        Set<String> keys = new LinkedHashSet<String>();
        if (environment instanceof ConfigurableEnvironment) {
            for (PropertySource<?> source : ((ConfigurableEnvironment) environment).getPropertySources()) {
                if (source instanceof EnumerablePropertySource) {
                    for (String name : ((EnumerablePropertySource<?>) source).getPropertyNames()) {
                        keys.add(name);
                    }
                }
            }
        }
        return keys;
    }

    private static Set<String> toSet(List<String> values) {
        if (values == null || values.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> set = new LinkedHashSet<String>();
        for (String v : values) {
            if (v == null) {
                continue;
            }
            for (String part : v.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    set.add(trimmed);
                }
            }
        }
        return set;
    }

    static long parseDurationMs(String raw, long defaultUnitMs, String key) {
        if (raw == null || raw.trim().isEmpty()) {
            return 0L;
        }
        String value = raw.trim().toLowerCase();
        long multiplier = defaultUnitMs;
        String number = value;
        if (value.endsWith("ms")) {
            multiplier = 1L;
            number = value.substring(0, value.length() - 2);
        } else if (value.endsWith("s")) {
            multiplier = 1000L;
            number = value.substring(0, value.length() - 1);
        } else if (value.endsWith("m")) {
            multiplier = 60_000L;
            number = value.substring(0, value.length() - 1);
        } else if (value.endsWith("h")) {
            multiplier = 3_600_000L;
            number = value.substring(0, value.length() - 1);
        } else if (value.endsWith("d")) {
            multiplier = 86_400_000L;
            number = value.substring(0, value.length() - 1);
        }
        try {
            return (long) (Double.parseDouble(number.trim()) * multiplier);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid duration for " + key + ": " + raw, e);
        }
    }

    private static long parseLong(String raw, String key) {
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid number for " + key + ": " + raw, e);
        }
    }

    private static int parseInt(String raw, String key) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid number for " + key + ": " + raw, e);
        }
    }
}
