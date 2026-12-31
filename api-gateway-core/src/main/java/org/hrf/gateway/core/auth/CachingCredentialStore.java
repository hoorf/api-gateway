package org.hrf.gateway.core.auth;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.hrf.gateway.spi.AppCredential;
import org.hrf.gateway.spi.CredentialStore;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Caffeine-backed credential cache wrapping any {@link CredentialStore} (local
 * configuration, database, remote credential service...).
 */
public class CachingCredentialStore implements CredentialStore {

    private final CredentialStore delegate;
    private final Cache<String, Optional<AppCredential>> cache;

    public CachingCredentialStore(CredentialStore delegate, long cacheSeconds) {
        if (delegate == null) {
            throw new IllegalArgumentException("delegate must not be null");
        }
        this.delegate = delegate;
        this.cache = Caffeine.newBuilder()
                .maximumSize(10_000)
                .expireAfterWrite(Math.max(1L, cacheSeconds), TimeUnit.SECONDS)
                .build();
    }

    public CredentialStore getDelegate() {
        return delegate;
    }

    @Override
    public AppCredential get(String appId) {
        if (appId == null) {
            return null;
        }
        Optional<AppCredential> cached = cache.get(appId, new java.util.function.Function<String, Optional<AppCredential>>() {
            @Override
            public Optional<AppCredential> apply(String key) {
                return Optional.ofNullable(delegate.get(key));
            }
        });
        return cached == null ? null : cached.orElse(null);
    }

    @Override
    public void revoke(String appId) {
        delegate.revoke(appId);
        if (appId != null) {
            cache.invalidate(appId);
        }
    }

    @Override
    public void put(AppCredential credential) {
        if (credential == null || credential.getAppId() == null) {
            return;
        }
        if (!delegate.isWritable()) {
            throw new UnsupportedOperationException("credential store is read-only");
        }
        delegate.put(credential);
        cache.put(credential.getAppId(), Optional.of(credential));
    }

    @Override
    public List<AppCredential> list() {
        return delegate.list();
    }

    @Override
    public boolean isWritable() {
        return delegate.isWritable();
    }

    public void invalidate(String appId) {
        if (appId != null) {
            cache.invalidate(appId);
        }
    }

    public void invalidateAll() {
        cache.invalidateAll();
    }
}
