package org.hrf.gateway.core.auth;

import org.hrf.gateway.spi.AppCredential;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class DynamicCredentialStoreTest {

    private static AppCredential credential(String appId, String secret, boolean enabled,
                                            Set<String> allowedApis, long expiresAt) {
        return new AppCredential(appId, secret, enabled, allowedApis, expiresAt);
    }

    private static Set<String> apis(String... values) {
        return new LinkedHashSet<String>(Arrays.asList(values));
    }

    private static Map<String, AppCredential> config(AppCredential... credentials) {
        Map<String, AppCredential> map = new LinkedHashMap<String, AppCredential>();
        for (AppCredential credential : credentials) {
            map.put(credential.getAppId(), credential);
        }
        return map;
    }

    @Test
    public void configOnlyReadReturnsConfigAndSourceConfig() {
        DynamicCredentialStore store = new DynamicCredentialStore(config(
                credential("app-active", "config-secret-123456", true, apis("api.a"), 0L),
                credential("app-disabled", "config-secret-223456", false, apis(), 0L),
                credential("app-expired", "config-secret-323456", true, apis(), 1L)));

        assertTrue(store.isWritable());
        assertNotNull(store.get("app-active"));
        assertEquals("config-secret-123456", store.get("app-active").getSecret());
        assertNull(store.get("missing"));
        assertNull(store.get(null));

        CredentialEntry active = store.entry("app-active");
        assertNotNull(active);
        assertEquals(CredentialSource.CONFIG, active.getSource());
        assertFalse(active.isRevoked());
        assertEquals(0L, active.getUpdatedAt());
        assertEquals(CredentialStatus.ACTIVE, active.getStatus());
        assertEquals(CredentialStatus.DISABLED, store.entry("app-disabled").getStatus());
        assertEquals(CredentialStatus.EXPIRED, store.entry("app-expired").getStatus());
        assertNull(store.entry("missing"));
        assertNull(store.entry(null));

        List<CredentialEntry> entries = store.entries(false);
        assertEquals(3, entries.size());
        for (CredentialEntry entry : entries) {
            assertEquals(CredentialSource.CONFIG, entry.getSource());
        }
        assertEquals(3, store.entries(true).size());
        assertEquals(3, store.list().size());
    }

    @Test
    public void dynamicPutFullyOverridesConfigForAllFields() {
        DynamicCredentialStore store = new DynamicCredentialStore(config(
                credential("app-a", "config-secret-123456", true, apis("api.config"), 111L)));

        store.put(credential("app-a", "dynamic-secret-123456", false, apis("api.dynamic"), 222L));

        AppCredential effective = store.get("app-a");
        assertNotNull(effective);
        assertEquals("dynamic-secret-123456", effective.getSecret());
        assertFalse(effective.isEnabled());
        assertEquals(apis("api.dynamic"), effective.getAllowedApis());
        assertEquals(222L, effective.getExpiresAt());

        CredentialEntry entry = store.entry("app-a");
        assertEquals(CredentialSource.DYNAMIC, entry.getSource());
        assertFalse(entry.isRevoked());
        assertTrue(entry.getUpdatedAt() > 0L);
        assertEquals(CredentialStatus.DISABLED, entry.getStatus());
        assertEquals(1, store.entries(false).size());
        assertEquals(CredentialSource.DYNAMIC, store.entries(false).get(0).getSource());
        assertEquals(1, store.list().size());
    }

    @Test
    public void replaceConfigKeepsDynamicOverridesAndDoesNotReviveTombstone() {
        DynamicCredentialStore store = new DynamicCredentialStore(config(
                credential("app-a", "config-secret-a-123456", true, apis("api.a"), 0L),
                credential("app-b", "config-secret-b-123456", true, apis("api.b"), 0L),
                credential("app-c", "config-secret-c-123456", true, apis("api.c"), 0L)));

        store.put(credential("app-a", "dynamic-secret-a-123456", false, apis("api.dyn"), 0L));
        store.revoke("app-b");

        Map<String, AppCredential> next = config(
                credential("app-a", "new-config-secret-a-123456", true, apis("api.new"), 0L),
                credential("app-b", "new-config-secret-b-123456", true, apis("api.new"), 0L),
                credential("app-d", "config-secret-d-123456", true, apis(), 0L));
        store.replaceConfig(next);

        AppCredential appA = store.get("app-a");
        assertNotNull(appA);
        assertEquals("dynamic-secret-a-123456", appA.getSecret());
        assertFalse(appA.isEnabled());
        assertEquals(apis("api.dyn"), appA.getAllowedApis());
        assertEquals(CredentialSource.DYNAMIC, store.entry("app-a").getSource());

        assertNull(store.get("app-b"));
        CredentialEntry tombstone = store.entry("app-b");
        assertNotNull(tombstone);
        assertTrue(tombstone.isRevoked());
        assertEquals(CredentialSource.DYNAMIC, tombstone.getSource());
        assertEquals(CredentialStatus.REVOKED, tombstone.getStatus());

        assertNull(store.get("app-c"));
        assertNull(store.entry("app-c"));
        assertNotNull(store.get("app-d"));
        assertEquals(CredentialSource.CONFIG, store.entry("app-d").getSource());

        List<CredentialEntry> active = store.entries(false);
        assertEquals(2, active.size());
        List<CredentialEntry> all = store.entries(true);
        assertEquals(3, all.size());
        int revoked = 0;
        for (CredentialEntry entry : all) {
            if (entry.isRevoked()) {
                revoked++;
                assertEquals("app-b", entry.getAppId());
            }
        }
        assertEquals(1, revoked);

        // A later refresh that still contains app-b must not resurrect the tombstone.
        store.replaceConfig(config(
                credential("app-b", "another-config-secret-b-123456", true, apis(), 0L)));
        assertNull(store.get("app-b"));
        assertTrue(store.entry("app-b").isRevoked());
    }

    @Test
    public void revokeWritesTombstoneAndRecreateReplacesIt() {
        DynamicCredentialStore store = new DynamicCredentialStore(config(
                credential("app-a", "config-secret-a-123456", true, apis("api.a"), 0L)));

        store.revoke("app-a");
        assertNull(store.get("app-a"));
        CredentialEntry tombstone = store.entry("app-a");
        assertNotNull(tombstone);
        assertTrue(tombstone.isRevoked());
        assertEquals(CredentialSource.DYNAMIC, tombstone.getSource());
        assertEquals(CredentialStatus.REVOKED, tombstone.getStatus());
        assertNull(tombstone.getCredential());
        assertTrue(store.list().isEmpty());
        assertTrue(store.entries(false).isEmpty());
        assertEquals(1, store.entries(true).size());

        store.put(credential("app-a", "recreated-secret-123456", true, apis("api.r"), 0L));
        AppCredential recreated = store.get("app-a");
        assertNotNull(recreated);
        assertEquals("recreated-secret-123456", recreated.getSecret());
        CredentialEntry entry = store.entry("app-a");
        assertFalse(entry.isRevoked());
        assertEquals(CredentialSource.DYNAMIC, entry.getSource());
        assertEquals(CredentialStatus.ACTIVE, entry.getStatus());
        assertEquals(1, store.list().size());
        assertEquals(1, store.entries(true).size());

        // Revoking an unknown appId still records a tombstone and can be recreated.
        store.revoke("never-seen");
        assertNull(store.get("never-seen"));
        assertTrue(store.entry("never-seen").isRevoked());
        store.put(credential("never-seen", "fresh-secret-123456", true, apis(), 0L));
        assertNotNull(store.get("never-seen"));
        assertFalse(store.entry("never-seen").isRevoked());
    }

    @Test
    public void configRemovalWithoutDynamicRecordReturnsNull() {
        DynamicCredentialStore store = new DynamicCredentialStore(config(
                credential("app-x", "config-secret-x-123456", true, apis(), 0L)));
        assertNotNull(store.get("app-x"));

        store.replaceConfig(Collections.<String, AppCredential>emptyMap());
        assertNull(store.get("app-x"));
        assertNull(store.entry("app-x"));
        assertTrue(store.entries(true).isEmpty());
        assertTrue(store.list().isEmpty());
    }

    @Test
    public void nullInputsAreIgnored() {
        DynamicCredentialStore store = new DynamicCredentialStore();
        store.put(null);
        store.put(credential(null, "secret-1234567890", true, apis(), 0L));
        store.revoke(null);
        assertTrue(store.list().isEmpty());
        assertTrue(store.entries(true).isEmpty());
    }
}
