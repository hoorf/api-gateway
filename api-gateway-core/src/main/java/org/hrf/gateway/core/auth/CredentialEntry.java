package org.hrf.gateway.core.auth;

import org.hrf.gateway.spi.AppCredential;

/**
 * Resolved credential record including its source metadata. For a tombstone
 * {@link #getCredential()} is {@code null} and {@link #isRevoked()} is true.
 */
public class CredentialEntry {

    private final String appId;
    private final AppCredential credential;
    private final CredentialSource source;
    private final boolean revoked;
    private final long updatedAt;

    public CredentialEntry(AppCredential credential, CredentialSource source, boolean revoked, long updatedAt) {
        this(credential == null ? null : credential.getAppId(), credential, source, revoked, updatedAt);
    }

    public CredentialEntry(String appId, AppCredential credential, CredentialSource source,
                           boolean revoked, long updatedAt) {
        this.appId = appId != null ? appId : (credential == null ? null : credential.getAppId());
        this.credential = credential;
        this.source = source;
        this.revoked = revoked;
        this.updatedAt = updatedAt;
    }

    public String getAppId() {
        return appId;
    }

    public AppCredential getCredential() {
        return credential;
    }

    public CredentialSource getSource() {
        return source;
    }

    public boolean isRevoked() {
        return revoked;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public CredentialStatus getStatus() {
        return getStatus(System.currentTimeMillis());
    }

    public CredentialStatus getStatus(long nowMillis) {
        if (revoked) {
            return CredentialStatus.REVOKED;
        }
        if (credential == null) {
            return CredentialStatus.DISABLED;
        }
        if (!credential.isEnabled()) {
            return CredentialStatus.DISABLED;
        }
        if (credential.isExpired(nowMillis)) {
            return CredentialStatus.EXPIRED;
        }
        return CredentialStatus.ACTIVE;
    }
}
