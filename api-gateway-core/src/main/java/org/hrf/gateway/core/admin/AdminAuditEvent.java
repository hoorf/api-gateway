package org.hrf.gateway.core.admin;

/** Immutable-style audit event for one credential mutation attempt. */
public class AdminAuditEvent {

    private long timestamp;
    private String action;
    private String appId;
    private String remoteIp;
    private String result;
    private String error;
    private String changedFields;
    private boolean enabled;
    private int allowedApiCount;
    private long expiresAt;
    private String source;

    public AdminAuditEvent() {
    }

    public AdminAuditEvent(long timestamp, String action, String appId, String remoteIp, String result,
                           String error, String changedFields, boolean enabled, int allowedApiCount,
                           long expiresAt, String source) {
        this.timestamp = timestamp;
        this.action = action;
        this.appId = appId;
        this.remoteIp = remoteIp;
        this.result = result;
        this.error = error;
        this.changedFields = changedFields;
        this.enabled = enabled;
        this.allowedApiCount = allowedApiCount;
        this.expiresAt = expiresAt;
        this.source = source;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId;
    }

    public String getRemoteIp() {
        return remoteIp;
    }

    public void setRemoteIp(String remoteIp) {
        this.remoteIp = remoteIp;
    }

    public String getResult() {
        return result;
    }

    public void setResult(String result) {
        this.result = result;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }

    public String getChangedFields() {
        return changedFields;
    }

    public void setChangedFields(String changedFields) {
        this.changedFields = changedFields;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getAllowedApiCount() {
        return allowedApiCount;
    }

    public void setAllowedApiCount(int allowedApiCount) {
        this.allowedApiCount = allowedApiCount;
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
}
