package org.hrf.gateway.core.auth;

import org.hrf.gateway.spi.AppCredential;
import org.hrf.gateway.spi.CredentialStore;
import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class CachingCredentialStoreTest {

    @Test
    public void negativeCacheHidesDelegateChangesUntilInvalidated() {
        CountingStore delegate = new CountingStore();
        CachingCredentialStore cache = new CachingCredentialStore(delegate, 60);

        assertNull(cache.get("app-a"));
        assertEquals(1, delegate.getCalls);
        assertNull(cache.get("app-a"));
        assertEquals("negative result must be cached", 1, delegate.getCalls);

        delegate.map.put("app-a", new AppCredential("app-a", "secret-1234567890"));
        assertNull("cached negative entry must hide delegate update", cache.get("app-a"));
        assertEquals(1, delegate.getCalls);

        cache.invalidate("app-a");
        assertNotNullAfterInvalidate(cache, delegate);
        assertEquals(2, delegate.getCalls);

        cache.invalidate(null);
        cache.invalidateAll();
        cache.get("app-a");
        assertEquals(3, delegate.getCalls);
    }

    private static void assertNotNullAfterInvalidate(CachingCredentialStore cache, CountingStore delegate) {
        AppCredential credential = cache.get("app-a");
        assertTrue(credential != null);
        assertEquals("secret-1234567890", credential.getSecret());
    }

    @Test
    public void putDelegatesCachesAndRevokeDelegatesAndInvalidates() {
        CountingStore delegate = new CountingStore();
        CachingCredentialStore cache = new CachingCredentialStore(delegate, 60);
        assertTrue(cache.isWritable());
        assertSame(delegate, cache.getDelegate());

        AppCredential credential = new AppCredential("app-a", "secret-1234567890");
        cache.put(credential);
        assertEquals(1, delegate.putCalls);
        assertSame("put must be visible in delegate", credential, delegate.map.get("app-a"));
        assertEquals(0, delegate.getCalls);
        AppCredential cached = cache.get("app-a");
        assertNotNull(cached);
        assertEquals("secret-1234567890", cached.getSecret());
        assertEquals("put must populate cache", 0, delegate.getCalls);
        assertEquals(1, cache.list().size());

        cache.revoke("app-a");
        assertEquals(1, delegate.revokeCalls);
        assertNull(delegate.map.get("app-a"));
        assertNull(cache.get("app-a"));
        assertEquals(1, delegate.getCalls);
    }

    @Test
    public void putOnReadOnlyDelegateThrowsWithoutPoisoningCache() {
        CredentialStore readOnly = new CredentialStore() {
            @Override
            public AppCredential get(String appId) {
                return null;
            }
        };
        CachingCredentialStore cache = new CachingCredentialStore(readOnly, 60);
        assertFalse(cache.isWritable());
        assertTrue(cache.list().isEmpty());
        try {
            cache.put(new AppCredential("app-a", "secret-1234567890"));
            fail("expected UnsupportedOperationException");
        } catch (UnsupportedOperationException e) {
            assertTrue(e.getMessage().contains("read-only"));
        }
        assertNull(cache.get("app-a"));
        try {
            cache.put(null);
        } catch (RuntimeException e) {
            fail("null credential must be ignored: " + e);
        }
    }

    @Test
    public void constructorRejectsNullDelegateAndNullGetReturnsNull() {
        try {
            new CachingCredentialStore(null, 60);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        CachingCredentialStore cache = new CachingCredentialStore(new CountingStore(), 60);
        assertNull(cache.get(null));
        assertNull(cache.get("missing"));
    }

    private static void assertNotNull(Object value) {
        assertTrue("expected non-null value", value != null);
    }

    private static final class CountingStore implements CredentialStore {
        private final Map<String, AppCredential> map = new LinkedHashMap<String, AppCredential>();
        private int getCalls;
        private int putCalls;
        private int revokeCalls;

        @Override
        public AppCredential get(String appId) {
            getCalls++;
            return appId == null ? null : map.get(appId);
        }

        @Override
        public void put(AppCredential credential) {
            putCalls++;
            if (credential != null && credential.getAppId() != null) {
                map.put(credential.getAppId(), credential);
            }
        }

        @Override
        public void revoke(String appId) {
            revokeCalls++;
            map.remove(appId);
        }

        @Override
        public boolean isWritable() {
            return true;
        }

        @Override
        public List<AppCredential> list() {
            return new ArrayList<AppCredential>(map.values());
        }
    }
}
