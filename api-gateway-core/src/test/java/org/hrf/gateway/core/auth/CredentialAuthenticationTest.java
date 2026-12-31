package org.hrf.gateway.core.auth;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.gateway.core.admin.AdminAuditEvent;
import org.hrf.gateway.core.admin.AdminAuditSink;
import org.hrf.gateway.core.admin.CredentialAdminService;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.model.AuthResult;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.spi.CredentialStore;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CredentialAuthenticationTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String API = "api.auth";
    private static final String PARAMS = "{\"id\":\"42\"}";

    private AtomicLong clock;
    private DynamicCredentialStore store;
    private CredentialAdminService service;
    private AuthClient client;

    @Before
    public void setUp() {
        clock = new AtomicLong(NOW);
        GatewaySettings settings = new GatewaySettings();
        settings.setAuthEnabled(true);
        settings.setClockSkewSeconds(300L);
        settings.setNonceTtlSeconds(600L);
        SettingsHolder holder = new SettingsHolder(settings);
        store = new DynamicCredentialStore();
        service = new CredentialAdminService(store, new NoopAuditSink(), 16);
        client = new AuthClient(store, holder, clock);
    }

    @Test
    public void createdCredentialAuthenticatesAndRevokedCredentialFails() {
        service.create("auth-app", "auth-secret-123456", true, null, 0L);
        assertSuccess(client.authenticate("auth-app", "auth-secret-123456"), "auth-app");

        service.revoke("auth-app");
        AuthResult revoked = client.authenticate("auth-app", "auth-secret-123456");
        assertUnauthorized(revoked);
        assertEquals("invalid app credential", revoked.getMessage());
    }

    @Test
    public void disabledCredentialRejectedWith401AndReenabledCredentialWorks() {
        service.create("disabled-app", "disabled-secret-123456", false, null, 0L);
        AuthResult disabled = client.authenticate("disabled-app", "disabled-secret-123456");
        assertUnauthorized(disabled);
        assertEquals("invalid app credential", disabled.getMessage());

        service.update("disabled-app", true, null, null);
        assertSuccess(client.authenticate("disabled-app", "disabled-secret-123456"), "disabled-app");
    }

    @Test
    public void expiredCredentialRejectedWith401AndCanBeMadeActiveAgain() {
        service.create("expiry-app", "expiry-secret-123456", true, null, NOW + 1000L);
        assertSuccess(client.authenticate("expiry-app", "expiry-secret-123456"), "expiry-app");

        clock.set(NOW + 2000L);
        AuthResult expired = client.authenticate("expiry-app", "expiry-secret-123456");
        assertUnauthorized(expired);
        assertEquals("invalid app credential", expired.getMessage());

        service.update("expiry-app", null, null, 0L);
        assertSuccess(client.authenticate("expiry-app", "expiry-secret-123456"), "expiry-app");

        clock.set(NOW + 3000L);
        service.create("already-expired", "already-secret-123456", true, null, 1L);
        assertUnauthorized(client.authenticate("already-expired", "already-secret-123456"));
    }

    @Test
    public void allowedApisRestrictionReturns403AndUpdatesTakeEffect() {
        service.create("scoped-app", "scoped-secret-123456", true,
                Collections.singletonList("api.one"), 0L);
        assertSuccess(client.authenticate("scoped-app", "scoped-secret-123456", "api.one"),
                "scoped-app");

        AuthResult forbidden = client.authenticate("scoped-app", "scoped-secret-123456", "api.two");
        assertForbidden(forbidden);
        assertEquals("app is not authorized for this api", forbidden.getMessage());

        service.update("scoped-app", null, Collections.singletonList("api.two"), null);
        assertForbidden(client.authenticate("scoped-app", "scoped-secret-123456", "api.one"));
        assertSuccess(client.authenticate("scoped-app", "scoped-secret-123456", "api.two"),
                "scoped-app");

        service.update("scoped-app", null, Collections.<String>emptyList(), null);
        assertSuccess(client.authenticate("scoped-app", "scoped-secret-123456", "api.anything"),
                "scoped-app");
    }

    @Test
    public void rotateMakesOldSecretInvalidAndNewSecretValid() {
        service.create("rotate-auth-app", "old-auth-secret-123456", true, null, 0L);
        assertSuccess(client.authenticate("rotate-auth-app", "old-auth-secret-123456"),
                "rotate-auth-app");

        Map<String, Object> rotated = service.rotate("rotate-auth-app",
                json("{\"secret\":\"rotated-auth-secret-123456\"}"));
        assertEquals("rotated-auth-secret-123456", rotated.get("secret"));

        AuthResult oldSecret = client.authenticate("rotate-auth-app", "old-auth-secret-123456");
        assertUnauthorized(oldSecret);
        assertEquals("invalid signature", oldSecret.getMessage());
        assertSuccess(client.authenticate("rotate-auth-app", "rotated-auth-secret-123456"),
                "rotate-auth-app");

        Map<String, Object> autoRotated = service.rotate("rotate-auth-app");
        String generated = (String) autoRotated.get("secret");
        assertNotNull(generated);
        assertNotEquals("rotated-auth-secret-123456", generated);
        assertUnauthorized(client.authenticate("rotate-auth-app", "rotated-auth-secret-123456"));
        assertSuccess(client.authenticate("rotate-auth-app", generated), "rotate-auth-app");
    }

    @Test
    public void wrongSecretAndUnknownAppAreRejectedWith401() {
        service.create("known-app", "known-secret-123456", true, null, 0L);

        AuthResult wrongSecret = client.authenticate("known-app", "wrong-secret-123456");
        assertUnauthorized(wrongSecret);
        assertEquals("invalid signature", wrongSecret.getMessage());

        AuthResult unknown = client.authenticate("unknown-app", "known-secret-123456");
        assertUnauthorized(unknown);
        assertEquals("invalid app credential", unknown.getMessage());
        assertNull(store.get("unknown-app"));
    }

    private static JsonObject json(String raw) {
        return new JsonParser().parse(raw).getAsJsonObject();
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
