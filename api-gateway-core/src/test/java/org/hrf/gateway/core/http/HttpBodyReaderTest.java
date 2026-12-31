package org.hrf.gateway.core.http;

import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayException;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import javax.servlet.ReadListener;
import javax.servlet.ServletInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class HttpBodyReaderTest {

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void readsBodyWithinLimitAndClosesStream() throws Exception {
        byte[] body = bytes("hello");
        CountingRequest request = new CountingRequest(body.length, body, false);

        String result = HttpBodyReader.readUtf8(request, body.length);

        assertEquals("hello", result);
        assertEquals(1, request.inputStreamCalls);
        assertEquals(body.length, request.stream.bytesRead);
        assertTrue(request.stream.closed);
    }

    @Test
    public void contentLengthOverLimitRejectsBeforeOpeningStream() {
        byte[] body = bytes("123456");
        CountingRequest request = new CountingRequest(body.length, body, false);

        try {
            HttpBodyReader.readUtf8(request, 5);
            fail("expected PAYLOAD_TOO_LARGE");
        } catch (GatewayException e) {
            assertEquals(ErrorCode.PAYLOAD_TOO_LARGE, e.getErrorCode());
            assertTrue(e.getMessage().contains("5"));
        }
        assertEquals("stream must not be opened when Content-Length is already too large",
                0, request.inputStreamCalls);
        assertFalse(request.stream.closed);
    }

    @Test
    public void unknownLengthStopsAfterMaxPlusOneBytesAndClosesStream() {
        byte[] body = bytes("0123456789");
        CountingRequest request = new CountingRequest(-1L, body, false);

        try {
            HttpBodyReader.readUtf8(request, 4);
            fail("expected PAYLOAD_TOO_LARGE");
        } catch (GatewayException e) {
            assertEquals(ErrorCode.PAYLOAD_TOO_LARGE, e.getErrorCode());
            assertTrue(e.getMessage().contains("4"));
        }
        assertEquals("must stop after maxBytes + 1 bytes", 5, request.stream.bytesRead);
        assertTrue("stream must be closed after limit violation", request.stream.closed);
    }

    @Test
    public void unknownLengthBodyWithinLimitIsAccepted() {
        byte[] body = bytes("abcd");
        CountingRequest request = new CountingRequest(-1L, body, false);

        String result = HttpBodyReader.readUtf8(request, 4);

        assertEquals("abcd", result);
        assertEquals(4, request.stream.bytesRead);
        assertTrue(request.stream.closed);
    }

    @Test
    public void ioFailureIsReportedAsParamError() {
        CountingRequest request = new CountingRequest(1L, bytes("x"), true);

        try {
            HttpBodyReader.readUtf8(request, 10);
            fail("expected PARAM_ERROR");
        } catch (GatewayException e) {
            assertEquals(ErrorCode.PARAM_ERROR, e.getErrorCode());
            assertTrue(e.getMessage().contains("failed to read request body"));
        }
    }

    @Test
    public void nonPositiveLimitIsRejected() {
        CountingRequest request = new CountingRequest(0L, new byte[0], false);
        for (long limit : new long[]{0L, -1L}) {
            try {
                HttpBodyReader.readUtf8(request, limit);
                fail("expected IllegalArgumentException for " + limit);
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage().contains("maxBytes"));
            }
        }
        assertEquals(0, request.inputStreamCalls);
    }

    private static final class CountingRequest extends MockHttpServletRequest {

        private final long declaredLength;
        private final CountingServletInputStream stream;
        private int inputStreamCalls;

        private CountingRequest(long declaredLength, byte[] body, boolean failOnRead) {
            this.declaredLength = declaredLength;
            this.stream = new CountingServletInputStream(body, failOnRead);
            setMethod("POST");
            setRequestURI("/api");
            setContentType("application/json");
        }

        @Override
        public long getContentLengthLong() {
            return declaredLength;
        }

        @Override
        public ServletInputStream getInputStream() {
            inputStreamCalls++;
            return stream;
        }
    }

    private static final class CountingServletInputStream extends ServletInputStream {

        private final ByteArrayInputStream delegate;
        private final boolean failOnRead;
        private int bytesRead;
        private boolean closed;

        private CountingServletInputStream(byte[] body, boolean failOnRead) {
            this.delegate = new ByteArrayInputStream(body);
            this.failOnRead = failOnRead;
        }

        @Override
        public int read() throws IOException {
            if (failOnRead) {
                throw new IOException("simulated read failure");
            }
            int value = delegate.read();
            if (value >= 0) {
                bytesRead++;
            }
            return value;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (failOnRead) {
                throw new IOException("simulated read failure");
            }
            int read = delegate.read(b, off, len);
            if (read > 0) {
                bytesRead += read;
            }
            return read;
        }

        @Override
        public boolean isFinished() {
            return delegate.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener readListener) {
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
