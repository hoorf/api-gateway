package org.hrf.gateway.core.auth;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * AppKey + HMAC-SHA256 signing utilities.
 *
 * <p>Canonical string (per architecture design):
 * {@code appId + timestamp + nonce + method + params}.</p>
 */
public final class HmacSignatureUtil {

    public static final String HEADER_APP_ID = "X-App-Id";
    public static final String HEADER_TIMESTAMP = "X-Timestamp";
    public static final String HEADER_NONCE = "X-Nonce";
    public static final String HEADER_SIGNATURE = "X-Signature";

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private HmacSignatureUtil() {
    }

    public static String canonicalString(String appId, String timestamp, String nonce, String method, String params) {
        return safe(appId) + safe(timestamp) + safe(nonce) + safe(method) + safe(params);
    }

    public static String sign(String secret, String appId, String timestamp, String nonce, String method, String params) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            byte[] raw = mac.doFinal(canonicalString(appId, timestamp, nonce, method, params)
                    .getBytes(StandardCharsets.UTF_8));
            return toHex(raw);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to compute HMAC signature", e);
        }
    }

    public static String sign(String secret, String appId, long timestampSeconds, String nonce, String method, String params) {
        return sign(secret, appId, String.valueOf(timestampSeconds), nonce, method, params);
    }

    /** Constant-time comparison of two hex signatures. */
    public static boolean constantTimeEquals(String expected, String provided) {
        if (expected == null || provided == null) {
            return false;
        }
        byte[] a = expected.trim().toLowerCase().getBytes(StandardCharsets.UTF_8);
        byte[] b = provided.trim().toLowerCase().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
