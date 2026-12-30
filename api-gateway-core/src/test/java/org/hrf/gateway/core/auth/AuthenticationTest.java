package org.hrf.gateway.core.auth;

import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.core.handler.AuthenticationHandler;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.AuthMode;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.spi.AppCredential;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Arrays;
import java.util.LinkedHashSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AuthenticationTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String SECRET = "super-secret-key";
    private static final String API = "org.hrf.user";
    private static final String PARAMS = "{\"id\":\"42\"}";

    private LocalCredentialStore credentialStore;
    private LocalNonceStore nonceStore;
    private SettingsHolder settingsHolder;
    private AuthenticationHandler handler;

    @Before
    public void setUp() {
        GatewaySettings settings = new GatewaySettings();
        settings.setAuthEnabled(true);
        settings.setClockSkewSeconds(300);
        settings.setNonceTtlSeconds(600);
        settingsHolder = new SettingsHolder(settings);
        credentialStore = new LocalCredentialStore();
        credentialStore.put(new AppCredential("app1", SECRET, true,
                new LinkedHashSet<String>(Arrays.asList(API)), 0L));
        nonceStore = new LocalNonceStore(() -> NOW);
        SignatureAuthentication authentication = new SignatureAuthentication(credentialStore, nonceStore,
                settingsHolder, () -> NOW);
        handler = new AuthenticationHandler(authentication, settingsHolder);
    }

    private GatewayContext context(AuthMode mode) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        GatewayContext ctx = new GatewayContext(req, new MockHttpServletResponse(), "req-1");
        ctx.setApiName(API);
        ctx.setRawParams(PARAMS);
        ApiDefinition def = new ApiDefinition(API);
        def.setAuthMode(mode);
        ctx.setApiDefinition(def);
        return ctx;
    }

    private void signHeaders(GatewayContext ctx, String appId, String secret, long timestampSeconds, String nonce,
                             String signatureMethod, String signatureParams) {
        MockHttpServletRequest req = (MockHttpServletRequest) ctx.getRequest();
        req.addHeader(HmacSignatureUtil.HEADER_APP_ID, appId);
        req.addHeader(HmacSignatureUtil.HEADER_TIMESTAMP, String.valueOf(timestampSeconds));
        req.addHeader(HmacSignatureUtil.HEADER_NONCE, nonce);
        String signature = HmacSignatureUtil.sign(secret, appId, String.valueOf(timestampSeconds), nonce,
                signatureMethod, signatureParams);
        req.addHeader(HmacSignatureUtil.HEADER_SIGNATURE, signature);
    }

    @Test
    public void validSignatureAuthenticatesAndSetsAppId() {
        GatewayContext ctx = context(AuthMode.REQUIRED);
        signHeaders(ctx, "app1", SECRET, NOW / 1000, "nonce-1", API, PARAMS);
        assertTrue(handler.preHandle(ctx));
        assertEquals("app1", ctx.getAppId());
        assertFalse(ctx.isFailed());
    }

    @Test
    public void invalidSignatureRejected() {
        GatewayContext ctx = context(AuthMode.REQUIRED);
        signHeaders(ctx, "app1", "wrong-secret", NOW / 1000, "nonce-1", API, PARAMS);
        assertFalse(handler.preHandle(ctx));
        assertEquals(ErrorCode.UNAUTHORIZED, ctx.getErrorCode());
        assertEquals(401, ctx.getErrorCode().getHttpStatus());
    }

    @Test
    public void tamperedParamsFailsSignature() {
        GatewayContext ctx = context(AuthMode.REQUIRED);
        signHeaders(ctx, "app1", SECRET, NOW / 1000, "nonce-1", API, "{\"id\":\"99\"}");
        assertFalse(handler.preHandle(ctx));
        assertEquals(ErrorCode.UNAUTHORIZED, ctx.getErrorCode());
    }

    @Test
    public void expiredTimestampRejected() {
        GatewayContext ctx = context(AuthMode.REQUIRED);
        signHeaders(ctx, "app1", SECRET, NOW / 1000 - 301, "nonce-1", API, PARAMS);
        assertFalse(handler.preHandle(ctx));
        assertEquals(ErrorCode.UNAUTHORIZED, ctx.getErrorCode());
    }

    @Test
    public void replayedNonceRejected() {
        long nowSec = NOW / 1000;
        GatewayContext first = context(AuthMode.REQUIRED);
        signHeaders(first, "app1", SECRET, nowSec, "nonce-replay", API, PARAMS);
        assertTrue(handler.preHandle(first));

        GatewayContext replay = context(AuthMode.REQUIRED);
        signHeaders(replay, "app1", SECRET, nowSec + 1, "nonce-replay", API, PARAMS);
        assertFalse(handler.preHandle(replay));
        assertEquals(ErrorCode.UNAUTHORIZED, replay.getErrorCode());
        assertTrue(replay.getErrorMessage().contains("replay"));
    }

    @Test
    public void unauthorizedApiRejectedWith403() {
        GatewayContext ctx = context(AuthMode.REQUIRED);
        ctx.setApiName("org.hrf.admin");
        signHeaders(ctx, "app1", SECRET, NOW / 1000, "nonce-forbidden", "org.hrf.admin", PARAMS);
        assertFalse(handler.preHandle(ctx));
        assertEquals(ErrorCode.FORBIDDEN, ctx.getErrorCode());
        assertEquals(403, ctx.getErrorCode().getHttpStatus());
    }

    @Test
    public void missingHeadersRejected() {
        GatewayContext ctx = context(AuthMode.REQUIRED);
        assertFalse(handler.preHandle(ctx));
        assertEquals(ErrorCode.UNAUTHORIZED, ctx.getErrorCode());
    }

    @Test
    public void revokedOrDisabledCredentialRejected() {
        GatewayContext ctx = context(AuthMode.REQUIRED);
        signHeaders(ctx, "app1", SECRET, NOW / 1000, "nonce-1", API, PARAMS);
        credentialStore.revoke("app1");
        assertFalse(handler.preHandle(ctx));
        assertEquals(ErrorCode.UNAUTHORIZED, ctx.getErrorCode());

        credentialStore.put(new AppCredential("app1", SECRET, false, null, 0L));
        GatewayContext ctx2 = context(AuthMode.REQUIRED);
        signHeaders(ctx2, "app1", SECRET, NOW / 1000, "nonce-2", API, PARAMS);
        assertFalse(handler.preHandle(ctx2));
        assertEquals(ErrorCode.UNAUTHORIZED, ctx2.getErrorCode());

        credentialStore.put(new AppCredential("app1", SECRET, true, null, NOW - 1));
        GatewayContext ctx3 = context(AuthMode.REQUIRED);
        signHeaders(ctx3, "app1", SECRET, NOW / 1000, "nonce-3", API, PARAMS);
        assertFalse(handler.preHandle(ctx3));
        assertEquals(ErrorCode.UNAUTHORIZED, ctx3.getErrorCode());
    }

    @Test
    public void authDisabledAndOptionalModesSkipWhenNoHeaders() {
        GatewayContext none = context(AuthMode.NONE);
        assertTrue(handler.preHandle(none));
        assertNull(none.getAppId());

        GatewayContext optional = context(AuthMode.OPTIONAL);
        assertTrue(handler.preHandle(optional));
        assertNull(optional.getAppId());

        GatewayContext optionalWithHeaders = context(AuthMode.OPTIONAL);
        signHeaders(optionalWithHeaders, "app1", SECRET, NOW / 1000, "nonce-opt", API, PARAMS);
        assertTrue(handler.preHandle(optionalWithHeaders));
        assertEquals("app1", optionalWithHeaders.getAppId());
    }

    @Test
    public void constantTimeComparisonWorks() {
        assertTrue(HmacSignatureUtil.constantTimeEquals("ABCD", "abcd"));
        assertFalse(HmacSignatureUtil.constantTimeEquals("abcd", "abce"));
        assertNotNull(HmacSignatureUtil.sign(SECRET, "app1", "1", "n", API, PARAMS));
    }

    @Test
    public void aesGcmEncryptDecryptAndSecretMasking() {
        String encrypted = AesGcmCipher.encrypt("my-secret", "key-material");
        assertFalse(encrypted.contains("my-secret"));
        assertEquals("my-secret", AesGcmCipher.decrypt(encrypted, "key-material"));
        AppCredential credential = new AppCredential("app1", "my-secret");
        assertFalse(credential.toString().contains("my-secret"));
    }
}
