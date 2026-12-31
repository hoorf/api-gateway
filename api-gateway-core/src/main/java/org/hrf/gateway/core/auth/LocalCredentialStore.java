package org.hrf.gateway.core.auth;

import org.hrf.gateway.spi.AppCredential;
import org.hrf.gateway.spi.CredentialStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory credential store with explicit revocation support.
 */
public class LocalCredentialStore implements CredentialStore {

    private final ConcurrentHashMap<String, AppCredential> credentials = new ConcurrentHashMap<String, AppCredential>();

    public LocalCredentialStore() {
    }

    public LocalCredentialStore(Map<String, AppCredential> initial) {
        if (initial != null) {
            credentials.putAll(initial);
        }
    }

    @Override
    public AppCredential get(String appId) {
        return appId == null ? null : credentials.get(appId);
    }

    @Override
    public void put(AppCredential credential) {
        if (credential != null && credential.getAppId() != null) {
            credentials.put(credential.getAppId(), credential);
        }
    }

    @Override
    public boolean isWritable() {
        return true;
    }

    @Override
    public List<AppCredential> list() {
        return new ArrayList<AppCredential>(credentials.values());
    }

    public void replaceAll(Map<String, AppCredential> next) {
        credentials.clear();
        if (next != null) {
            credentials.putAll(next);
        }
    }

    @Override
    public void revoke(String appId) {
        if (appId != null) {
            credentials.remove(appId);
        }
    }
}
