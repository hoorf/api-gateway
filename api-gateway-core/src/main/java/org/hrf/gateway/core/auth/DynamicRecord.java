package org.hrf.gateway.core.auth;

import org.hrf.gateway.spi.AppCredential;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Runtime dynamic credential record. A record with {@code revoked == true} is
 * a tombstone that suppresses the configuration baseline for the same appId.
 */
public class DynamicRecord {

    private String appId;
    private String secret;
    private boolean enabled;
    private Set<String> allowedApis = Collections.emptySet();
    private long expiresAt;
    private boolean revoked;
    private long updatedAt;

    public DynamicRecord() {
    }

    public DynamicRecord(String appId, String secret, boolean enabled, Set<String> allowedApis,
                         long expiresAt, boolean revoked, long updatedAt) {
        this.appId = appId;
        this.secret = secret;
        this.enabled = enabled;
        this.allowedApis = copySet(allowedApis);
        this.expiresAt = expiresAt;
        this.revoked = revoked;
        this.updatedAt = updatedAt;
    }

    private static Set<String> copySet(Set<String> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptySet();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<String>(source));
    }

    public AppCredential toCredential() {
        if (revoked || appId == null) {
            return null;
        }
        return new AppCredential(appId, secret, enabled, allowedApis, expiresAt);
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId;
    }

    public String getSecret() {
        return secret;
    }

    public void setSecret(String secret) {
        this.secret = secret;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Set<String> getAllowedApis() {
        return allowedApis;
    }

    public void setAllowedApis(Set<String> allowedApis) {
        this.allowedApis = copySet(allowedApis);
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(long expiresAt) {
        this.expiresAt = expiresAt;
    }

    public boolean isRevoked() {
        return revoked;
    }

    public void setRevoked(boolean revoked) {
        this.revoked = revoked;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }

    @Override
    public String toString() {
        return "DynamicRecord{appId='" + appId + "', secret='***', enabled=" + enabled
                + ", allowedApis=" + allowedApis + ", expiresAt=" + expiresAt
                + ", revoked=" + revoked + ", updatedAt=" + updatedAt + '}';
    }
}
