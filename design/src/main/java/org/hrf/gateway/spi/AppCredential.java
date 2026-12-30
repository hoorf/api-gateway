package org.hrf.gateway.spi;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Application credential. Secrets are never printed by {@link #toString()}.
 */
public class AppCredential {

    private final String appId;
    private final String secret;
    private final boolean enabled;
    private final Set<String> allowedApis;
    private final long expiresAt;

    public AppCredential(String appId, String secret) {
        this(appId, secret, true, null, 0L);
    }

    public AppCredential(String appId, String secret, boolean enabled, Set<String> allowedApis, long expiresAt) {
        this.appId = appId;
        this.secret = secret;
        this.enabled = enabled;
        this.allowedApis = allowedApis == null || allowedApis.isEmpty()
                ? Collections.<String>emptySet() : Collections.unmodifiableSet(new LinkedHashSet<String>(allowedApis));
        this.expiresAt = expiresAt;
    }

    public String getAppId() {
        return appId;
    }

    public String getSecret() {
        return secret;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Set<String> getAllowedApis() {
        return allowedApis;
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public boolean isExpired(long nowMillis) {
        return expiresAt > 0L && nowMillis > expiresAt;
    }

    /** Empty allowedApis means all APIs are permitted. */
    public boolean isAuthorizedFor(String apiName) {
        return allowedApis.isEmpty() || allowedApis.contains(apiName);
    }

    public boolean isUsable(long nowMillis) {
        return enabled && !isExpired(nowMillis) && secret != null && !secret.isEmpty();
    }

    @Override
    public String toString() {
        return "AppCredential{appId='" + appId + "', secret='***', enabled=" + enabled
                + ", allowedApis=" + allowedApis + ", expiresAt=" + expiresAt + '}';
    }
}
