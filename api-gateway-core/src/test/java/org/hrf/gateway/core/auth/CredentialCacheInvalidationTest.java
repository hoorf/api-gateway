package org.hrf.gateway.core.auth;

import org.hrf.gateway.core.admin.AdminAuditEvent;
import org.hrf.gateway.core.admin.AdminAuditSink;
import org.hrf.gateway.core.admin.CredentialAdminService;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.model.AuthResult;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.spi.AppCredential;
import org.hrf.gateway.spi.CredentialStore;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CredentialCacheInvalidationTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String API = "api.cache";
    private static final String PARAMS = "{\"id\":\"42\"}";

    private AtomicLong clock;
    private GatewaySettings settings;
    private SettingsHolder holder;
    private DynamicCredentialStore store;
    private CachingCredentialStore cache;
    private CredentialAdminService service;
    private AuthClient client;

    @Before
    public void setUp() {
        clock = new AtomicLong(NOW);
        settings = new GatewaySettings();
        settings.setAuthEnabled(true);
        settings.setClockSkewSeconds(300L);
        settings.setNonceTtlSeconds(600L);
        holder = new SettingsHolder(settings);
        store = new DynamicCredentialStore();
        cache = new CachingCredentialStore(store, 60);
        service = new CredentialAdminService(store, cache, new NoopAuditSink(), 16);
        client = new AuthClient(cache, holder, clock);
    }

    @Test
    public void negativeCacheThenCreateIsImmediatelyAuthenticatable() {
        AuthResult before = client.authenticate("cache-app", "cache-secret-123456");
        assertUnauthorized(before);
        assertEquals("invalid app credential", before.getMessage());
        assertNull(store.get("cache-app"));

        Map<String, Object> created = service.create("cache-app", "cache-secret-123456",
                true, null, 0L);
        assertEquals("cache-secret-123456", created.get("secret"));

        AuthResult after = client.authenticate("cache-app", "cache-secret-123456");
        assertSuccess(after, "cache-app");
    }

    @Test
    public void revokeIsImmediatelyEffectiveWithoutWaitingForTtl() {
        service.create("revoke-app", "revoke-secret-123456", true, null, 0L);
        assertSuccess(client.authenticate("revoke-app", "revoke-secret-123456"), "revoke-app");

        service.revoke("revoke-app");
        AuthResult afterRevoke = client.authenticate("revoke-app", "revoke-secret-123456");
        assertUnauthorized(afterRevoke);
        assertEquals("invalid app credential", afterRevoke.getMessage());
        assertNull(store.get("revoke-app"));
    }

    @Test
    public void rotateInvalidatesCacheOldSecretRejectedNewAccepted() {
        service.create("rotate-app", "old-secret-1234567890", true, null, 0L);
        assertSuccess(client.authenticate("rotate-app", "old-secret-1234567890"), "rotate-app");

        Map<String, Object> rotated = service.rotate("rotate-app");
        String newSecret = (String) rotated.get("secret");
        assertNotNull(newSecret);
        assertNotEquals("old-secret-1234567890", newSecret);

        assertUnauthorized(client.authenticate("rotate-app", "old-secret-1234567890"));
        assertSuccess(client.authenticate("rotate-app", newSecret), "rotate-app");
        assertEquals(newSecret, store.get("rotate-app").getSecret());
    }

    @Test
    public void updateEnabledAndAllowedApisAreImmediatelyEffective() {
        service.create("update-app", "update-secret-123456", true,
                Collections.singletonList("api.allowed"), 0L);
        assertSuccess(client.authenticate("update-app", "update-secret-123456", "api.allowed"),
                "update-app");
        assertForbidden(client.authenticate("update-app", "update-secret-123456", "api.denied"));

        service.update("update-app", false, null, null);
        AuthResult disabled = client.authenticate("update-app", "update-secret-123456", "api.allowed");
        assertUnauthorized(disabled);
        assertEquals("invalid app credential", disabled.getMessage());

        service.update("update-app", true, null, null);
        assertSuccess(client.authenticate("update-app", "update-secret-123456", "api.allowed"),
                "update-app");

        service.update("update-app", null, Collections.singletonList("api.denied"), null);
        assertForbidden(client.authenticate("update-app", "update-secret-123456", "api.allowed"));
        assertSuccess(client.authenticate("update-app", "update-secret-123456", "api.denied"),
                "update-app");

        service.update("update-app", null, Collections.<String>emptyList(), null);
        assertSuccess(client.authenticate("update-app", "update-secret-123456", "api.anything"),
                "update-app");
    }

    @Test
    public void replaceConfigAndInvalidateAllMakesConfiguredCredentialImmediatelyAvailable() {
        DynamicCredentialStore dynamic = new DynamicCredentialStore();
        CachingCredentialStore caching = new CachingCredentialStore(dynamic, 60);
        AuthClient localClient = new AuthClient(caching, holder, clock);

        assertUnauthorized(localClient.authenticate("cfg-app", "cfg-secret-1234567890"));
        Map<String, AppCredential> config = new LinkedHashMap<String, AppCredential>();
        config.put("cfg-app", new AppCredential("cfg-app", "cfg-secret-1234567890"));
        dynamic.replaceConfig(config);

        assertNull("negative cache should still hide the new config until invalidated",
                caching.get("cfg-app"));
        caching.invalidateAll();
        assertSuccess(localClient.authenticate("cfg-app", "cfg-secret-1234567890"), "cfg-app");
    }

    @Test
    public void directStoreWithoutCacheWorksForAllAdminMutations() {
        DynamicCredentialStore direct = new DynamicCredentialStore();
        CredentialAdminService directService = new CredentialAdminService(direct, new NoopAuditSink(), 16);
        AuthClient directClient = new AuthClient(direct, holder, clock);

        directService.create("direct-app", "direct-secret-123456", true, null, 0L);
        assertSuccess(directClient.authenticate("direct-app", "direct-secret-123456"), "direct-app");

        directService.update("direct-app", false, null, null);
        assertUnauthorized(directClient.authenticate("direct-app", "direct-secret-123456"));
        directService.update("direct-app", true, null, null);
        assertSuccess(directClient.authenticate("direct-app", "direct-secret-123456"), "direct-app");

        Map<String, Object> rotated = directService.rotate("direct-app");
        String newSecret = (String) rotated.get("secret");
        assertUnauthorized(directClient.authenticate("direct-app", "direct-secret-123456"));
        assertSuccess(directClient.authenticate("direct-app", newSecret), "direct-app");

        directService.revoke("direct-app");
        assertUnauthorized(directClient.authenticate("direct-app", newSecret));
    }

    private static void assertSuccess(AuthResult result, String appId) {
        assertTrue("expected success but was " + result.getErrorCode() + ": " + result.getMessage(),
                result.isSuccess());
        assertEquals(appId, result.getAppId());
        assertNull(result.getErrorCode());
    }

    private static void assertUnauthorized(AuthResult result) {
        assertFalse(result.isSuccess());
        assertEquals(ErrorCode.UNAUTHORIZED, result.getErrorCode());
        assertEquals(401, result.getErrorCode().getHttpStatus());
    }

    private static void assertForbidden(AuthResult result) {
        assertFalse(result.isSuccess());
        assertEquals(ErrorCode.FORBIDDEN, result.getErrorCode());
        assertEquals(403, result.getErrorCode().getHttpStatus());
    }

    private static final class AuthClient {
        private final SignatureAuthentication authentication;
        private final AtomicLong clock;
        private final AtomicLong sequence = new AtomicLong();

        private AuthClient(CredentialStore store, SettingsHolder holder, AtomicLong clock) {
            this.clock = clock;
            this.authentication = new SignatureAuthentication(store,
                    new LocalNonceStore(() -> clock.get()), holder, () -> clock.get());
        }

        private AuthResult authenticate(String appId, String secret) {
            return authenticate(appId, secret, API);
        }

        private AuthResult authenticate(String appId, String secret, String api) {
            long now = clock.get();
            String timestamp = String.valueOf(now / 1000L);
            String nonce = "nonce-" + sequence.incrementAndGet();
            String signature = HmacSignatureUtil.sign(secret, appId, timestamp, nonce, api, PARAMS);
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.addHeader(HmacSignatureUtil.HEADER_APP_ID, appId);
            request.addHeader(HmacSignatureUtil.HEADER_TIMESTAMP, timestamp);
            request.addHeader(HmacSignatureUtil.HEADER_NONCE, nonce);
            request.addHeader(HmacSignatureUtil.HEADER_SIGNATURE, signature);
            GatewayContext context = new GatewayContext(request, new MockHttpServletResponse(), "req");
            context.setApiName(api);
            context.setRawParams(PARAMS);
            return authentication.authenticate(context);
        }
    }

    private static final class NoopAuditSink implements AdminAuditSink {
        @Override
        public void record(AdminAuditEvent event) {
        }
    }
}
