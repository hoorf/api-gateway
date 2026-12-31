package org.hrf.gateway.core.admin;

import java.util.ArrayList;
import java.util.List;

/**
 * Masked credential response view. Deliberately has no secret field so Gson
 * can never serialize a plaintext secret in list/detail/update responses.
 */
public class CredentialView {

    private String appId;
    private boolean enabled;
    private List<String> allowedApis = new ArrayList<String>();
    private long expiresAt;
    private String source;
    private String status;
    private long updatedAt;
    private boolean hasSecret;

    public CredentialView() {
    }

    public CredentialView(String appId, boolean enabled, List<String> allowedApis, long expiresAt,
                          String source, String status, long updatedAt, boolean hasSecret) {
        this.appId = appId;
        this.enabled = enabled;
        this.allowedApis = allowedApis == null ? new ArrayList<String>() : new ArrayList<String>(allowedApis);
        this.expiresAt = expiresAt;
        this.source = source;
        this.status = status;
        this.updatedAt = updatedAt;
        this.hasSecret = hasSecret;
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getAllowedApis() {
        return allowedApis;
    }

    public void setAllowedApis(List<String> allowedApis) {
        this.allowedApis = allowedApis == null ? new ArrayList<String>() : new ArrayList<String>(allowedApis);
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(long expiresAt) {
        this.expiresAt = expiresAt;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }

    public boolean isHasSecret() {
        return hasSecret;
    }

    public boolean getHasSecret() {
        return hasSecret;
    }

    public void setHasSecret(boolean hasSecret) {
        this.hasSecret = hasSecret;
    }
}
