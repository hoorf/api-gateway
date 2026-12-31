package org.hrf.gateway.core.auth;

import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.model.AuthResult;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.spi.AppCredential;
import org.hrf.gateway.spi.CredentialStore;
import org.hrf.gateway.spi.NonceStore;

import javax.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Default AppKey + HMAC-SHA256 authentication implementation.
 */
public class SignatureAuthentication implements org.hrf.Authentication {

    private final CredentialStore credentialStore;
    private final NonceStore nonceStore;
    private final SettingsHolder settingsHolder;
    private final LongSupplier clockMillis;

    public SignatureAuthentication(CredentialStore credentialStore, NonceStore nonceStore,
                                   SettingsHolder settingsHolder) {
        this(credentialStore, nonceStore, settingsHolder, new LongSupplier() {
            @Override
            public long getAsLong() {
                return System.currentTimeMillis();
            }
        });
    }

    public SignatureAuthentication(CredentialStore credentialStore, NonceStore nonceStore,
                                   SettingsHolder settingsHolder, LongSupplier clockMillis) {
        this.credentialStore = credentialStore;
        this.nonceStore = nonceStore;
        this.settingsHolder = settingsHolder;
        this.clockMillis = clockMillis;
    }

    @Override
    public AuthResult authenticate(GatewayContext ctx) {
        HttpServletRequest request = ctx.getRequest();
        String appId = request.getHeader(HmacSignatureUtil.HEADER_APP_ID);
        String timestamp = request.getHeader(HmacSignatureUtil.HEADER_TIMESTAMP);
        String nonce = request.getHeader(HmacSignatureUtil.HEADER_NONCE);
        String signature = request.getHeader(HmacSignatureUtil.HEADER_SIGNATURE);
        if (blank(appId) || blank(timestamp) || blank(nonce) || blank(signature)) {
            return AuthResult.failure(ErrorCode.UNAUTHORIZED, "missing authentication headers");
        }

        long timestampMillis;
        try {
            long parsed = Long.parseLong(timestamp.trim());
            timestampMillis = timestamp.trim().length() >= 13 ? parsed : parsed * 1000L;
        } catch (NumberFormatException e) {
            return AuthResult.failure(ErrorCode.UNAUTHORIZED, "invalid timestamp");
        }

        GatewaySettings settings = settingsHolder.get();
        long now = clockMillis.getAsLong();
        long skewMillis = Math.max(0L, settings.getClockSkewSeconds() * 1000L);
        if (Math.abs(now - timestampMillis) > skewMillis) {
            return AuthResult.failure(ErrorCode.UNAUTHORIZED, "timestamp expired");
        }

        AppCredential credential = credentialStore.get(appId);
        if (credential == null || !credential.isUsable(now)) {
            return AuthResult.failure(ErrorCode.UNAUTHORIZED, "invalid app credential");
        }

        String signingPayload = ctx.isJsonBody()
                ? (ctx.getRawBody() == null ? "" : ctx.getRawBody())
                : (ctx.getRawParams() == null ? "" : ctx.getRawParams());
        String expected = HmacSignatureUtil.sign(credential.getSecret(), appId, timestamp.trim(), nonce,
                ctx.getApiName() == null ? "" : ctx.getApiName(), signingPayload);
        if (!HmacSignatureUtil.constantTimeEquals(expected, signature)) {
            return AuthResult.failure(ErrorCode.UNAUTHORIZED, "invalid signature");
        }

        String nonceKey = appId + ":" + nonce;
        Duration nonceTtl = Duration.ofSeconds(Math.max(1L, settings.getNonceTtlSeconds()));
        if (!nonceStore.saveIfAbsent(nonceKey, nonceTtl)) {
            return AuthResult.failure(ErrorCode.UNAUTHORIZED, "replayed nonce");
        }

        if (!credential.isAuthorizedFor(ctx.getApiName())) {
            return AuthResult.failure(ErrorCode.FORBIDDEN, "app is not authorized for this api");
        }
        return AuthResult.success(appId);
    }

    private static boolean blank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
