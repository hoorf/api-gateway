package org.hrf.gateway.core.admin;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.gateway.core.auth.CredentialEntry;
import org.hrf.gateway.core.auth.CredentialSource;
import org.hrf.gateway.core.auth.CredentialStatus;
import org.hrf.gateway.core.auth.DynamicCredentialStore;
import org.hrf.gateway.spi.AppCredential;
import org.hrf.gateway.spi.CredentialStore;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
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
import static org.junit.Assert.fail;

public class CredentialAdminServiceTest {

    private DynamicCredentialStore store;
    private CredentialAdminService service;

    @Before
    public void setUp() {
        store = new DynamicCredentialStore();
        service = new CredentialAdminService(store, new NoopAuditSink(), 16);
    }

    private static CredentialAdminService serviceFor(DynamicCredentialStore target) {
        return new CredentialAdminService(target, new NoopAuditSink(), 16);
    }

    private static JsonObject json(String raw) {
        return new JsonParser().parse(raw).getAsJsonObject();
    }

    private static AdminApiException expectError(int status, Runnable action) {
        try {
            action.run();
            fail("expected AdminApiException with status " + status);
            return null;
        } catch (AdminApiException e) {
            assertEquals(status, e.getHttpStatus());
            return e;
        }
    }

    private static AdminApiException assertErrorContains(int status, String messagePart, Runnable action) {
        AdminApiException e = expectError(status, action);
        assertNotNull(e.getMessage());
        assertTrue("message should contain '" + messagePart + "' but was '" + e.getMessage() + "'",
                e.getMessage().contains(messagePart));
        return e;
    }

    private static String repeat(char value, int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            sb.append(value);
        }
        return sb.toString();
    }

    private static Map<String, AppCredential> config(AppCredential... credentials) {
        Map<String, AppCredential> map = new LinkedHashMap<String, AppCredential>();
        for (AppCredential credential : credentials) {
            map.put(credential.getAppId(), credential);
        }
        return map;
    }

    private static CredentialView findView(List<CredentialView> views, String appId) {
        for (CredentialView view : views) {
            if (appId.equals(view.getAppId())) {
                return view;
            }
        }
        return null;
    }

    @Test
    public void createRejectsInvalidAppIdSecretTypesAndUnknownFields() {
        assertErrorContains(400, "request body", () -> service.create((JsonObject) null));
        assertErrorContains(400, "appId", () -> service.create(json("{}")));
        assertErrorContains(400, "appId", () -> service.create(json("{\"appId\":123}")));
        assertErrorContains(400, "appId", () -> service.create(json("{\"appId\":true}")));

        String[] badAppIds = {"", "a/b", "bad id", "bad@id", "bad:id", repeat('a', 65)};
        for (String badAppId : badAppIds) {
            final JsonObject body = new JsonObject();
            body.addProperty("appId", badAppId);
            assertErrorContains(400, "invalid appId", () -> service.create(body));
        }

        assertErrorContains(400, "appId", () -> service.create(json("{\"appId\":\"\"}")));

        assertErrorContains(400, "too short",
                () -> service.create(json("{\"appId\":\"app-short\",\"secret\":\"tiny-secret\"}")));
        assertErrorContains(400, "too long",
                () -> service.create(json("{\"appId\":\"app-long\",\"secret\":\""
                        + repeat('s', 257) + "\"}")));

        JsonObject numericSecret = new JsonObject();
        numericSecret.addProperty("appId", "app-num-secret");
        numericSecret.addProperty("secret", 1234567890123456L);
        assertErrorContains(400, "secret must be a string", () -> service.create(numericSecret));

        JsonObject booleanSecret = new JsonObject();
        booleanSecret.addProperty("appId", "app-bool-secret");
        booleanSecret.addProperty("secret", true);
        assertErrorContains(400, "secret must be a string", () -> service.create(booleanSecret));

        JsonObject arraySecret = new JsonObject();
        arraySecret.addProperty("appId", "app-array-secret");
        arraySecret.add("secret", new JsonArray());
        assertErrorContains(400, "secret must be a string", () -> service.create(arraySecret));

        assertErrorContains(400, "enabled must be a boolean",
                () -> service.create(json("{\"appId\":\"app-enabled\",\"enabled\":\"true\"}")));
        assertErrorContains(400, "enabled must be a boolean",
                () -> service.create(json("{\"appId\":\"app-enabled\",\"enabled\":1}")));
        assertErrorContains(400, "enabled must be a boolean",
                () -> service.create(json("{\"appId\":\"app-enabled\",\"enabled\":null}")));

        assertErrorContains(400, "unknown field: extra",
                () -> service.create(json("{\"appId\":\"app-unknown\",\"extra\":1}")));

        assertTrue("failed validation must not create records", store.entries(true).isEmpty());
        assertTrue(store.list().isEmpty());
    }

    @Test
    public void createValidatesAllowedApisAndExpiresAtStrictly() {
        String[] badAllowedBodies = {
                "{\"appId\":\"bad-apis\",\"allowedApis\":\"api.a\"}",
                "{\"appId\":\"bad-apis\",\"allowedApis\":{\"a\":1}}",
                "{\"appId\":\"bad-apis\",\"allowedApis\":[1]}",
                "{\"appId\":\"bad-apis\",\"allowedApis\":[true]}",
                "{\"appId\":\"bad-apis\",\"allowedApis\":[null]}",
                "{\"appId\":\"bad-apis\",\"allowedApis\":[{}]}",
                "{\"appId\":\"bad-apis\",\"allowedApis\":null}"
        };
        for (String raw : badAllowedBodies) {
            final JsonObject body = json(raw);
            assertErrorContains(400, "allowedApis", () -> service.create(body));
        }
        assertErrorContains(400, "non-empty",
                () -> service.create(json("{\"appId\":\"bad-apis\",\"allowedApis\":[\"\"]}")));
        assertErrorContains(400, "non-empty",
                () -> service.create(json("{\"appId\":\"bad-apis\",\"allowedApis\":[\"   \"]}")));

        String[] badExpiresBodies = {
                "{\"appId\":\"bad-exp\",\"expiresAt\":-1}",
                "{\"appId\":\"bad-exp\",\"expiresAt\":-1000}",
                "{\"appId\":\"bad-exp\",\"expiresAt\":1.5}",
                "{\"appId\":\"bad-exp\",\"expiresAt\":0.0}",
                "{\"appId\":\"bad-exp\",\"expiresAt\":\"123\"}",
                "{\"appId\":\"bad-exp\",\"expiresAt\":true}",
                "{\"appId\":\"bad-exp\",\"expiresAt\":null}",
                "{\"appId\":\"bad-exp\",\"expiresAt\":9223372036854775808}"
        };
        for (String raw : badExpiresBodies) {
            final JsonObject body = json(raw);
            assertErrorContains(400, "expiresAt", () -> service.create(body));
        }
        assertTrue(store.entries(true).isEmpty());
    }

    @Test
    public void createGeneratesDefaultSecretAndDefaultsAndDeduplicatesAllowedApis() {
        Map<String, Object> defaults = service.create(json("{\"appId\":\"app-default\"}"));
        String generated = (String) defaults.get("secret");
        assertNotNull(generated);
        assertEquals(43, generated.length());
        assertTrue(generated.matches("[A-Za-z0-9_-]{43}"));
        assertFalse(generated.contains("="));
        assertEquals("app-default", defaults.get("appId"));
        assertEquals(Boolean.TRUE, defaults.get("enabled"));
        assertTrue(((List<?>) defaults.get("allowedApis")).isEmpty());
        assertEquals(0L, defaults.get("expiresAt"));
        assertEquals("DYNAMIC", defaults.get("source"));
        assertEquals("ACTIVE", defaults.get("status"));
        assertEquals(Boolean.TRUE, defaults.get("hasSecret"));
        assertTrue(((Long) defaults.get("updatedAt")).longValue() > 0L);

        AppCredential stored = store.get("app-default");
        assertNotNull(stored);
        assertEquals(generated, stored.getSecret());
        assertTrue(stored.isEnabled());
        assertTrue(stored.getAllowedApis().isEmpty());
        assertEquals(0L, stored.getExpiresAt());

        Map<String, Object> nullSecret = service.create(
                json("{\"appId\":\"app-null-secret\",\"secret\":null}"));
        String auto = (String) nullSecret.get("secret");
        assertNotNull(auto);
        assertEquals(43, auto.length());
        assertFalse(auto.equals(generated));

        Map<String, Object> explicit = service.create(json(
                "{\"appId\":\"app-explicit\",\"secret\":\"explicit-secret-123456\","
                        + "\"enabled\":false,\"allowedApis\":[\"api.z\",\"api.a\",\"api.z\"],"
                        + "\"expiresAt\":1}"));
        assertEquals("explicit-secret-123456", explicit.get("secret"));
        assertEquals(Boolean.FALSE, explicit.get("enabled"));
        assertEquals(Arrays.asList("api.z", "api.a"), explicit.get("allowedApis"));
        assertEquals(1L, explicit.get("expiresAt"));
        assertEquals("DISABLED", explicit.get("status"));
        assertEquals(Boolean.TRUE, explicit.get("hasSecret"));
        AppCredential explicitStored = store.get("app-explicit");
        assertEquals("explicit-secret-123456", explicitStored.getSecret());
        assertEquals(2, explicitStored.getAllowedApis().size());
        assertTrue(explicitStored.getAllowedApis().contains("api.z"));
        assertTrue(explicitStored.getAllowedApis().contains("api.a"));

        Map<String, Object> min = service.create(json(
                "{\"appId\":\"app-min-secret\",\"secret\":\"0123456789abcdef\"}"));
        assertEquals("0123456789abcdef", min.get("secret"));
        String maxSecret = repeat('m', 256);
        Map<String, Object> max = service.create(json(
                "{\"appId\":\"app-max-secret\",\"secret\":\"" + maxSecret + "\"}"));
        assertEquals(maxSecret, max.get("secret"));
        Map<String, Object> maxAppId = service.create(json(
                "{\"appId\":\"" + repeat('a', 64) + "\",\"secret\":\"0123456789abcdef\"}"));
        assertEquals(repeat('a', 64), maxAppId.get("appId"));
    }

    @Test
    public void createRejectsDuplicateActiveCredentialAndAllowsTombstoneRecreate() {
        DynamicCredentialStore configured = new DynamicCredentialStore(config(
                new AppCredential("cfg-exists", "config-secret-123456")));
        CredentialAdminService configuredService = serviceFor(configured);

        assertErrorContains(409, "credential already exists: cfg-exists", () -> configuredService.create(
                json("{\"appId\":\"cfg-exists\",\"secret\":\"another-secret-123456\"}")));
        assertEquals("config-secret-123456", configured.get("cfg-exists").getSecret());

        configuredService.create(json("{\"appId\":\"dyn-dup\",\"secret\":\"first-secret-123456\"}"));
        assertErrorContains(409, "credential already exists: dyn-dup", () -> configuredService.create(
                json("{\"appId\":\"dyn-dup\",\"secret\":\"second-secret-123456\"}")));
        assertEquals("first-secret-123456", configured.get("dyn-dup").getSecret());

        configuredService.revoke("cfg-exists");
        Map<String, Object> recreated = configuredService.create(
                json("{\"appId\":\"cfg-exists\",\"secret\":\"recreated-secret-123456\"}"));
        assertEquals("DYNAMIC", recreated.get("source"));
        assertEquals("ACTIVE", recreated.get("status"));
        assertEquals("recreated-secret-123456", configured.get("cfg-exists").getSecret());
        assertFalse(configured.entry("cfg-exists").isRevoked());

        configured.revoke("only-tomb");
        Map<String, Object> fromTombstone = configuredService.create(
                json("{\"appId\":\"only-tomb\",\"secret\":\"from-tomb-secret-123456\"}"));
        assertEquals("ACTIVE", fromTombstone.get("status"));
        assertEquals("from-tomb-secret-123456", configured.get("only-tomb").getSecret());
    }

    @Test
    public void updateValidatesBodyAndTargetAndProducesDynamicOverridePreservingSecret() {
        DynamicCredentialStore configured = new DynamicCredentialStore(config(
                new AppCredential("cfg-app", "config-secret-123456", true,
                        new LinkedHashSet<String>(Arrays.asList("api.a", "api.b")), 9999999999999L)));
        CredentialAdminService configuredService = serviceFor(configured);

        assertErrorContains(404, "credential not found", () -> configuredService.update("no-such",
                json("{\"enabled\":false}")));
        assertErrorContains(400, "invalid appId", () -> configuredService.update("bad/id",
                json("{\"enabled\":false}")));
        assertErrorContains(400, "request body", () -> configuredService.update("cfg-app",
                (JsonObject) null));
        assertErrorContains(400, "at least one updatable field", () -> configuredService.update("cfg-app",
                json("{}")));
        assertErrorContains(400, "unknown field: secret", () -> configuredService.update("cfg-app",
                json("{\"secret\":\"new-secret-123456\"}")));
        assertErrorContains(400, "unknown field: extra", () -> configuredService.update("cfg-app",
                json("{\"extra\":1}")));
        assertErrorContains(400, "enabled must be a boolean", () -> configuredService.update("cfg-app",
                json("{\"enabled\":\"false\"}")));
        assertErrorContains(400, "enabled must be a boolean", () -> configuredService.update("cfg-app",
                json("{\"enabled\":null}")));
        assertErrorContains(400, "allowedApis", () -> configuredService.update("cfg-app",
                json("{\"allowedApis\":\"api.a\"}")));
        assertErrorContains(400, "allowedApis", () -> configuredService.update("cfg-app",
                json("{\"allowedApis\":[1]}")));
        assertErrorContains(400, "expiresAt", () -> configuredService.update("cfg-app",
                json("{\"expiresAt\":-1}")));
        assertErrorContains(400, "expiresAt", () -> configuredService.update("cfg-app",
                json("{\"expiresAt\":1.5}")));
        assertErrorContains(400, "expiresAt", () -> configuredService.update("cfg-app",
                json("{\"expiresAt\":\"123\"}")));

        CredentialView updated = configuredService.update("cfg-app", json("{\"allowedApis\":[\"api.c\"]}"));
        assertEquals("cfg-app", updated.getAppId());
        assertTrue(updated.isEnabled());
        assertEquals(Collections.singletonList("api.c"), updated.getAllowedApis());
        assertEquals(9999999999999L, updated.getExpiresAt());
        assertEquals("DYNAMIC", updated.getSource());
        assertEquals("ACTIVE", updated.getStatus());
        assertTrue(updated.isHasSecret());
        assertTrue(updated.getUpdatedAt() > 0L);
        AppCredential overridden = configured.get("cfg-app");
        assertEquals("config-secret-123456", overridden.getSecret());
        assertTrue(overridden.isEnabled());
        assertEquals(Collections.singletonList("api.c"), new ArrayList<String>(overridden.getAllowedApis()));
        assertEquals(9999999999999L, overridden.getExpiresAt());
        CredentialEntry entry = configured.entry("cfg-app");
        assertEquals(CredentialSource.DYNAMIC, entry.getSource());

        configured.replaceConfig(config(new AppCredential("cfg-app", "new-config-secret-123456", false,
                new LinkedHashSet<String>(Collections.singletonList("api.x")), 999L)));
        AppCredential afterRefresh = configured.get("cfg-app");
        assertEquals("config-secret-123456", afterRefresh.getSecret());
        assertTrue(afterRefresh.isEnabled());
        assertEquals(Collections.singletonList("api.c"), new ArrayList<String>(afterRefresh.getAllowedApis()));
        assertEquals(9999999999999L, afterRefresh.getExpiresAt());

        CredentialView disabled = configuredService.update("cfg-app", json("{\"enabled\":false}"));
        assertFalse(disabled.isEnabled());
        assertEquals("DISABLED", disabled.getStatus());
        assertEquals(Collections.singletonList("api.c"), disabled.getAllowedApis());
        assertEquals(9999999999999L, disabled.getExpiresAt());
        assertEquals("config-secret-123456", configured.get("cfg-app").getSecret());

        CredentialView expired = configuredService.update("cfg-app",
                json("{\"enabled\":true,\"expiresAt\":1}"));
        assertTrue(expired.isEnabled());
        assertEquals("EXPIRED", expired.getStatus());

        CredentialView activeAgain = configuredService.update("cfg-app", json("{\"expiresAt\":0}"));
        assertEquals("ACTIVE", activeAgain.getStatus());
        assertEquals("config-secret-123456", configured.get("cfg-app").getSecret());

        configuredService.create(json("{\"appId\":\"dyn-u\",\"secret\":\"dyn-secret-123456\"}"));
        CredentialView dynUpdated = configuredService.update("dyn-u", json("{\"allowedApis\":[\"api.d\"]}"));
        assertEquals("DYNAMIC", dynUpdated.getSource());
        assertEquals(Collections.singletonList("api.d"), dynUpdated.getAllowedApis());
        assertEquals("dyn-secret-123456", configured.get("dyn-u").getSecret());
    }

    @Test
    public void rotateValidationAndPreservationAndNotFoundSemantics() {
        DynamicCredentialStore configured = new DynamicCredentialStore(config(
                new AppCredential("rot-cfg", "old-config-secret-1234", false,
                        new LinkedHashSet<String>(Collections.singletonList("api.r")), 9999999999999L)));
        CredentialAdminService configuredService = serviceFor(configured);

        assertErrorContains(404, "credential not found", () -> configuredService.rotate("no-such"));
        assertErrorContains(400, "invalid appId", () -> configuredService.rotate("bad/id"));

        Map<String, Object> rotatedCfg = configuredService.rotate("rot-cfg",
                json("{\"secret\":\"new-rotated-secret-123456\"}"));
        assertEquals("new-rotated-secret-123456", rotatedCfg.get("secret"));
        assertEquals("rot-cfg", rotatedCfg.get("appId"));
        assertEquals(Boolean.FALSE, rotatedCfg.get("enabled"));
        assertEquals(Collections.singletonList("api.r"), rotatedCfg.get("allowedApis"));
        assertEquals(9999999999999L, rotatedCfg.get("expiresAt"));
        assertEquals("DYNAMIC", rotatedCfg.get("source"));
        assertEquals("DISABLED", rotatedCfg.get("status"));
        assertEquals(Boolean.TRUE, rotatedCfg.get("hasSecret"));
        AppCredential cfgStored = configured.get("rot-cfg");
        assertEquals("new-rotated-secret-123456", cfgStored.getSecret());
        assertFalse(cfgStored.isEnabled());
        assertTrue(cfgStored.getAllowedApis().contains("api.r"));
        assertEquals(9999999999999L, cfgStored.getExpiresAt());

        configuredService.create(json(
                "{\"appId\":\"rot-dyn\",\"secret\":\"old-dyn-secret-12345\",\"allowedApis\":[\"api.d\"]}"));
        Map<String, Object> auto = configuredService.rotate("rot-dyn", json("{}"));
        String firstGenerated = (String) auto.get("secret");
        assertNotNull(firstGenerated);
        assertEquals(43, firstGenerated.length());
        assertFalse("old-dyn-secret-12345".equals(firstGenerated));
        assertEquals("ACTIVE", auto.get("status"));
        assertEquals(Collections.singletonList("api.d"), auto.get("allowedApis"));
        assertEquals(firstGenerated, configured.get("rot-dyn").getSecret());

        Map<String, Object> autoNull = configuredService.rotate("rot-dyn", (JsonObject) null);
        String secondGenerated = (String) autoNull.get("secret");
        assertNotNull(secondGenerated);
        assertFalse(firstGenerated.equals(secondGenerated));
        assertEquals(secondGenerated, configured.get("rot-dyn").getSecret());

        assertErrorContains(400, "too short", () -> configuredService.rotate("rot-dyn",
                json("{\"secret\":\"too-short\"}")));
        assertErrorContains(400, "too long", () -> configuredService.rotate("rot-dyn",
                json("{\"secret\":\"" + repeat('z', 257) + "\"}")));
        assertErrorContains(400, "secret must be a string", () -> configuredService.rotate("rot-dyn",
                json("{\"secret\":123}")));
        assertErrorContains(400, "secret must be a string", () -> configuredService.rotate("rot-dyn",
                json("{\"secret\":null}")));
        assertErrorContains(400, "unknown field: foo", () -> configuredService.rotate("rot-dyn",
                json("{\"foo\":\"bar\"}")));
        assertEquals("failed rotates must keep the previous secret", secondGenerated,
                configured.get("rot-dyn").getSecret());

        configuredService.create(json("{\"appId\":\"rot-tomb\",\"secret\":\"tomb-secret-123456\"}"));
        configuredService.revoke("rot-tomb");
        assertErrorContains(404, "credential is revoked: rot-tomb",
                () -> configuredService.rotate("rot-tomb"));
        assertErrorContains(404, "credential is revoked: rot-tomb",
                () -> configuredService.update("rot-tomb", json("{\"enabled\":true}")));
    }

    @Test
    public void revokeIsIdempotentAndListAndDetailViewsExposeMaskedStatuses() {
        DynamicCredentialStore configured = new DynamicCredentialStore(config(
                new AppCredential("cfg-active", "active-secret-123456", true,
                        new LinkedHashSet<String>(Collections.singletonList("api.a")), 0L),
                new AppCredential("cfg-disabled", "disabled-secret-123456", false, null, 0L),
                new AppCredential("cfg-expired", "expired-secret-123456", true, null, 1L),
                new AppCredential("cfg-tomb", "tomb-secret-123456", true, null, 0L)));
        CredentialAdminService configuredService = serviceFor(configured);

        assertErrorContains(404, "credential not found",
                () -> configuredService.revoke("never-existed"));
        assertErrorContains(400, "invalid appId", () -> configuredService.revoke("bad/id"));

        CredentialView revoked = configuredService.revoke("cfg-tomb");
        assertEquals("cfg-tomb", revoked.getAppId());
        assertFalse(revoked.isEnabled());
        assertTrue(revoked.getAllowedApis().isEmpty());
        assertEquals(0L, revoked.getExpiresAt());
        assertEquals("DYNAMIC", revoked.getSource());
        assertEquals("REVOKED", revoked.getStatus());
        assertFalse(revoked.isHasSecret());
        assertTrue(revoked.getUpdatedAt() > 0L);
        assertNull(configured.get("cfg-tomb"));

        CredentialView revokedAgain = configuredService.revoke("cfg-tomb");
        assertEquals("REVOKED", revokedAgain.getStatus());
        assertEquals(revoked.getUpdatedAt(), revokedAgain.getUpdatedAt());

        List<CredentialView> active = configuredService.list();
        assertEquals(3, active.size());
        CredentialView activeView = findView(active, "cfg-active");
        assertNotNull(activeView);
        assertEquals("CONFIG", activeView.getSource());
        assertEquals(0L, activeView.getUpdatedAt());
        assertEquals("ACTIVE", activeView.getStatus());
        assertTrue(activeView.isEnabled());
        assertTrue(activeView.isHasSecret());
        assertEquals(Collections.singletonList("api.a"), activeView.getAllowedApis());
        CredentialView disabledView = findView(active, "cfg-disabled");
        assertEquals("DISABLED", disabledView.getStatus());
        assertEquals("CONFIG", disabledView.getSource());
        CredentialView expiredView = findView(active, "cfg-expired");
        assertEquals("EXPIRED", expiredView.getStatus());
        assertNull(findView(active, "cfg-tomb"));

        List<CredentialView> withRevoked = configuredService.list(true);
        assertEquals(4, withRevoked.size());
        CredentialView tombView = findView(withRevoked, "cfg-tomb");
        assertNotNull(tombView);
        assertEquals("REVOKED", tombView.getStatus());
        assertEquals("DYNAMIC", tombView.getSource());
        assertFalse(tombView.isHasSecret());

        CredentialView detailTomb = configuredService.detail("cfg-tomb");
        assertEquals("REVOKED", detailTomb.getStatus());
        assertEquals("DYNAMIC", detailTomb.getSource());
        assertErrorContains(404, "credential not found", () -> configuredService.detail("never"));
        assertErrorContains(400, "invalid appId", () -> configuredService.detail("bad/id"));

        configuredService.create(json("{\"appId\":\"dyn-rev\",\"secret\":\"dyn-rev-secret-123456\"}"));
        CredentialView dynRevoked = configuredService.revoke("dyn-rev");
        assertEquals("REVOKED", dynRevoked.getStatus());
        assertNull(configured.get("dyn-rev"));
        assertErrorContains(404, "credential is revoked: dyn-rev",
                () -> configuredService.update("dyn-rev", json("{\"enabled\":true}")));
        assertErrorContains(404, "credential is revoked: dyn-rev",
                () -> configuredService.rotate("dyn-rev"));

        configured.replaceConfig(config(
                new AppCredential("cfg-tomb", "new-config-tomb-secret-123456", true, null, 0L)));
        assertNull(configured.get("cfg-tomb"));
        assertEquals("REVOKED", configuredService.detail("cfg-tomb").getStatus());
        assertNull(findView(configuredService.list(), "cfg-tomb"));
    }

    @Test
    public void readOnlyExternalStoreReturns501AndViewsAreExternal() {
        final AppCredential external = new AppCredential("ext-app", "external-secret-123456",
                true, new LinkedHashSet<String>(Collections.singletonList("api.ext")), 0L);
        ReadOnlyCredentialStore readOnly = new ReadOnlyCredentialStore(external);
        CredentialAdminService externalService = new CredentialAdminService(readOnly,
                new NoopAuditSink(), 16);

        CredentialView detail = externalService.detail("ext-app");
        assertEquals("ext-app", detail.getAppId());
        assertEquals("EXTERNAL", detail.getSource());
        assertEquals(0L, detail.getUpdatedAt());
        assertEquals("ACTIVE", detail.getStatus());
        assertTrue(detail.isHasSecret());
        assertErrorContains(404, "credential not found", () -> externalService.detail("missing"));
        assertErrorContains(400, "invalid appId", () -> externalService.detail("bad/id"));

        List<CredentialView> listed = externalService.list();
        assertEquals(1, listed.size());
        assertEquals("EXTERNAL", listed.get(0).getSource());

        assertErrorContains(501, "credential store is read-only", () -> externalService.create(
                json("{\"appId\":\"new-app\",\"secret\":\"new-secret-123456\"}")));
        assertErrorContains(501, "credential store is read-only", () -> externalService.update("ext-app",
                json("{\"enabled\":false}")));
        assertErrorContains(501, "credential store is read-only", () -> externalService.rotate("ext-app"));
        assertErrorContains(501, "credential store is read-only", () -> externalService.revoke("ext-app"));

        assertEquals(0, readOnly.revokeCalls);
        assertEquals("external-secret-123456", readOnly.get("ext-app").getSecret());
        assertEquals("ACTIVE", externalService.detail("ext-app").getStatus());
    }

    @Test
    public void configuredSecretMinLengthIsEnforcedForCreateAndRotate() {
        DynamicCredentialStore strictStore = new DynamicCredentialStore();
        CredentialAdminService strict = new CredentialAdminService(strictStore, new NoopAuditSink(), 32);
        assertErrorContains(400, "minimum length is 32", () -> strict.create(json(
                "{\"appId\":\"strict-app\",\"secret\":\"0123456789012345678901234567890\"}")));
        assertEquals(0, strictStore.entries(true).size());
        strict.create(json("{\"appId\":\"strict-app\",\"secret\":\"" + repeat('a', 32) + "\"}"));
        assertNotNull(strictStore.get("strict-app"));
        assertErrorContains(400, "minimum length is 32", () -> strict.rotate("strict-app",
                json("{\"secret\":\"" + repeat('b', 31) + "\"}")));
        assertEquals(repeat('a', 32), strictStore.get("strict-app").getSecret());
        strict.rotate("strict-app", json("{\"secret\":\"" + repeat('c', 32) + "\"}"));
        assertEquals(repeat('c', 32), strictStore.get("strict-app").getSecret());

        DynamicCredentialStore looseStore = new DynamicCredentialStore();
        CredentialAdminService loose = new CredentialAdminService(looseStore, new NoopAuditSink(), 8);
        assertErrorContains(400, "minimum length is 8", () -> loose.create(json(
                "{\"appId\":\"loose-app\",\"secret\":\"1234567\"}")));
        loose.create(json("{\"appId\":\"loose-app\",\"secret\":\"12345678\"}"));
        assertEquals("12345678", looseStore.get("loose-app").getSecret());
    }

    private static final class ReadOnlyCredentialStore implements CredentialStore {
        private final AppCredential credential;
        private int revokeCalls;

        private ReadOnlyCredentialStore(AppCredential credential) {
            this.credential = credential;
        }

        @Override
        public AppCredential get(String appId) {
            return credential.getAppId().equals(appId) ? credential : null;
        }

        @Override
        public List<AppCredential> list() {
            return Collections.singletonList(credential);
        }

        @Override
        public void revoke(String appId) {
            revokeCalls++;
        }
    }

    private static final class NoopAuditSink implements AdminAuditSink {
        @Override
        public void record(AdminAuditEvent event) {
        }
    }
}
