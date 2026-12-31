package org.hrf.gateway.core.http;

import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayException;

import javax.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Bounded request body reader shared by the gateway entry parser (and later
 * admin request bodies). Enforces the byte limit before reading when
 * Content-Length is known, and stops after {@code maxBytes + 1} bytes for
 * chunked/unknown-length requests.
 */
public final class HttpBodyReader {

    private HttpBodyReader() {
    }

    public static String readUtf8(HttpServletRequest request, long maxBytes) throws GatewayException {
        if (maxBytes <= 0L) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        if (request == null) {
            return "";
        }
        long contentLength = request.getContentLengthLong();
        if (contentLength > maxBytes) {
            throw tooLarge(maxBytes);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        InputStream in = null;
        try {
            in = request.getInputStream();
            if (in == null) {
                return "";
            }
            byte[] buffer = new byte[8192];
            long total = 0L;
            long hardLimit = maxBytes == Long.MAX_VALUE ? Long.MAX_VALUE : maxBytes + 1L;
            while (true) {
                long remaining = hardLimit - total;
                if (remaining <= 0L) {
                    break;
                }
                int toRead = (int) Math.min((long) buffer.length, remaining);
                int read = in.read(buffer, 0, toRead);
                if (read < 0) {
                    break;
                }
                if (read == 0) {
                    continue;
                }
                total += read;
                if (total > maxBytes) {
                    throw tooLarge(maxBytes);
                }
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (GatewayException e) {
            throw e;
        } catch (IOException e) {
            throw new GatewayException(ErrorCode.PARAM_ERROR, "failed to read request body", e);
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    private static GatewayException tooLarge(long maxBytes) {
        return new GatewayException(ErrorCode.PAYLOAD_TOO_LARGE,
                "request body exceeds maximum allowed size of " + maxBytes + " bytes");
    }
}
