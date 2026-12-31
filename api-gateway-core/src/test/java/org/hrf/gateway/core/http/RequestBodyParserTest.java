package org.hrf.gateway.core.http;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.GatewayException;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class RequestBodyParserTest {

    private static final long DEFAULT_MAX = 1024L * 1024L;

    private final Gson gson = new GsonBuilder().serializeNulls().create();

    private RequestBodyParser parser() {
        return new RequestBodyParser(DEFAULT_MAX, gson);
    }

    private MockHttpServletRequest jsonRequest(String contentType, String body) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod("POST");
        request.setRequestURI("/api");
        if (contentType != null) {
            request.setContentType(contentType);
        }
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private GatewayContext context(MockHttpServletRequest request) {
        return new GatewayContext(request, new MockHttpServletResponse(), "req-" + System.nanoTime());
    }

    private GatewayException expectGatewayException(RequestBodyParser parser, GatewayContext ctx) {
        try {
            parser.prepare(ctx);
            fail("expected GatewayException");
            return null;
        } catch (GatewayException e) {
            return e;
        }
    }

    private void assertJsonError(String body, ErrorCode expectedCode, String expectedMessagePart) {
        GatewayContext ctx = context(jsonRequest("application/json", body));
        GatewayException exception = expectGatewayException(parser(), ctx);
        assertEquals(expectedCode, exception.getErrorCode());
        assertTrue("unexpected message: " + exception.getMessage(),
                exception.getMessage().contains(expectedMessagePart));
        assertFalse(ctx.isJsonBody());
    }

    private static String jsonBodyOfByteLength(int byteLength) {
        String prefix = "{\"method\":\"test.echo\",\"params\":{\"p\":\"";
        String suffix = "\"}}";
        int padding = byteLength - prefix.getBytes(StandardCharsets.UTF_8).length
                - suffix.getBytes(StandardCharsets.UTF_8).length;
        assertTrue("byte length too small: " + byteLength, padding >= 0);
        StringBuilder sb = new StringBuilder(byteLength);
        sb.append(prefix);
        for (int i = 0; i < padding; i++) {
            sb.append('a');
        }
        sb.append(suffix);
        assertEquals(byteLength, sb.toString().getBytes(StandardCharsets.UTF_8).length);
        return sb.toString();
    }

    @Test
    public void applicationJsonParsesMethodParamsAndRawBody() {
        String body = "{\"method\":\"test.echo\",\"params\":{\"name\":\"world\",\"age\":18,\"active\":true,"
                + "\"nested\":{\"k\":\"v\"},\"tags\":[\"a\",\"b\"]}}";
        GatewayContext ctx = context(jsonRequest("application/json", body));

        parser().prepare(ctx);

        assertTrue(ctx.isJsonBody());
        assertEquals(body, ctx.getRawBody());
        assertNull(ctx.getRawParams());
        assertEquals("test.echo", ctx.getApiName());
        assertTrue(ctx.isParamsParsed());
        assertNull(ctx.getParamsParseError());
        Map<String, Object> params = ctx.getParams();
        assertEquals(5, params.size());
        assertEquals("world", params.get("name"));
        assertTrue(params.get("age") instanceof Number);
        assertEquals(18.0d, ((Number) params.get("age")).doubleValue(), 0.0d);
        assertEquals(Boolean.TRUE, params.get("active"));
        assertTrue(params.get("nested") instanceof Map);
        assertEquals("v", ((Map<?, ?>) params.get("nested")).get("k"));
        assertTrue(params.get("tags") instanceof List);
        assertEquals(Arrays.asList("a", "b"), (List<?>) params.get("tags"));
    }

    @Test
    public void acceptsUtf8CharsetCaseInsensitivelyAndVendorPlusJson() {
        String[] contentTypes = {
                "application/json; charset=UTF-8",
                "APPLICATION/JSON; charset=utf-8",
                "application/json;charset=\"Utf-8\"",
                "application/vnd.test+json",
                "application/problem+json; charset=UTF-8"
        };
        for (int i = 0; i < contentTypes.length; i++) {
            String body = "{\"method\":\"test.echo\",\"params\":{\"name\":\"n" + i + "\"}}";
            GatewayContext ctx = context(jsonRequest(contentTypes[i], body));

            parser().prepare(ctx);

            assertTrue(contentTypes[i], ctx.isJsonBody());
            assertEquals(contentTypes[i], body, ctx.getRawBody());
            assertEquals(contentTypes[i], "test.echo", ctx.getApiName());
            assertEquals(contentTypes[i], "n" + i, ctx.getParams().get("name"));
        }
    }

    @Test
    public void paramsOmittedAndExplicitNullAreBothEmptyMaps() {
        String[] bodies = {
                "{\"method\":\"test.ping\"}",
                "{\"method\":\"test.ping\",\"params\":null}"
        };
        for (String body : bodies) {
            GatewayContext ctx = context(jsonRequest("application/json", body));

            parser().prepare(ctx);

            assertTrue(ctx.isJsonBody());
            assertEquals("test.ping", ctx.getApiName());
            assertTrue(ctx.isParamsParsed());
            assertNull(ctx.getParamsParseError());
            assertNotNull(ctx.getParams());
            assertTrue(ctx.getParams().isEmpty());
        }
    }

    @Test
    public void rejectsEmptyWhitespaceAndMalformedJsonWith400() {
        GatewayContext empty = context(jsonRequest("application/json", ""));
        GatewayException emptyEx = expectGatewayException(parser(), empty);
        assertEquals(ErrorCode.PARAM_ERROR, emptyEx.getErrorCode());
        assertTrue(emptyEx.getMessage().contains("request body must not be empty"));

        GatewayContext whitespace = context(jsonRequest("application/json", "   \n\t "));
        GatewayException whitespaceEx = expectGatewayException(parser(), whitespace);
        assertEquals(ErrorCode.PARAM_ERROR, whitespaceEx.getErrorCode());
        assertTrue(whitespaceEx.getMessage().contains("request body must not be empty"));

        String[] malformed = {
                "{",
                "{\"method\":\"test.echo\"",
                "{\"method\":\"test.echo\",}",
                "{\"method\":\"test.echo\"} trailing",
                "{not-json}"
        };
        for (String body : malformed) {
            assertJsonError(body, ErrorCode.PARAM_ERROR, "malformed JSON request body");
        }
    }

    @Test
    public void rejectsNonObjectRootWith400() {
        String[] bodies = {"[]", "[{\"method\":\"x\"}]", "\"str\"", "123", "true", "null"};
        for (String body : bodies) {
            assertJsonError(body, ErrorCode.PARAM_ERROR, "request body must be a JSON object");
        }
    }

    @Test
    public void rejectsMissingOrInvalidMethodWith400() {
        String[] bodies = {
                "{}",
                "{\"method\":123}",
                "{\"method\":true}",
                "{\"method\":null}",
                "{\"method\":[]}",
                "{\"method\":{}}",
                "{\"method\":\"\"}",
                "{\"method\":\"   \"}"
        };
        for (String body : bodies) {
            assertJsonError(body, ErrorCode.PARAM_ERROR, "method must be a non-empty string");
        }
    }

    @Test
    public void rejectsNonObjectParamsWith400() {
        String[] bodies = {
                "{\"method\":\"test.echo\",\"params\":[]}",
                "{\"method\":\"test.echo\",\"params\":\"text\"}",
                "{\"method\":\"test.echo\",\"params\":123}",
                "{\"method\":\"test.echo\",\"params\":true}"
        };
        for (String body : bodies) {
            assertJsonError(body, ErrorCode.PARAM_ERROR, "params must be a JSON object");
        }
    }

    @Test
    public void rejectsUnsupportedMediaTypesAndCharsetsWith415() {
        GatewayContext textPlain = context(jsonRequest("text/plain", "{\"method\":\"test.echo\"}"));
        GatewayException textPlainEx = expectGatewayException(parser(), textPlain);
        assertEquals(ErrorCode.UNSUPPORTED_MEDIA_TYPE, textPlainEx.getErrorCode());
        assertTrue(textPlainEx.getMessage().contains("unsupported content type: text/plain"));

        GatewayContext xml = context(jsonRequest("application/xml", "<method>test.echo</method>"));
        GatewayException xmlEx = expectGatewayException(parser(), xml);
        assertEquals(ErrorCode.UNSUPPORTED_MEDIA_TYPE, xmlEx.getErrorCode());
        assertTrue(xmlEx.getMessage().contains("unsupported content type: application/xml"));

        String[] badCharsets = {
                "application/json; charset=GBK",
                "application/json; charset=UTF-16",
                "application/vnd.test+json; charset=ISO-8859-1"
        };
        for (String contentType : badCharsets) {
            GatewayContext ctx = context(jsonRequest(contentType, "{\"method\":\"test.echo\"}"));
            GatewayException ex = expectGatewayException(parser(), ctx);
            assertEquals(contentType, ErrorCode.UNSUPPORTED_MEDIA_TYPE, ex.getErrorCode());
            assertTrue(contentType, ex.getMessage().contains("charset"));
        }
    }

    @Test
    public void legacyModeSupportsMissingContentTypeFormAndQueryParameters() {
        MockHttpServletRequest noContentType = new MockHttpServletRequest();
        noContentType.setMethod("POST");
        noContentType.setContent("{\"ignored\":true}".getBytes(StandardCharsets.UTF_8));
        noContentType.addParameter("method", "test.echo");
        noContentType.addParameter("params", "{\"name\":\"legacy\"}");
        GatewayContext noContentTypeCtx = context(noContentType);
        parser().prepare(noContentTypeCtx);
        assertFalse(noContentTypeCtx.isJsonBody());
        assertNull(noContentTypeCtx.getRawBody());
        assertEquals("test.echo", noContentTypeCtx.getApiName());
        assertEquals("{\"name\":\"legacy\"}", noContentTypeCtx.getRawParams());
        assertEquals("legacy", noContentTypeCtx.getParams().get("name"));

        MockHttpServletRequest form = new MockHttpServletRequest();
        form.setMethod("POST");
        form.setContentType("application/x-www-form-urlencoded; charset=UTF-8");
        form.addParameter("method", "test.echo");
        form.addParameter("params", "{\"name\":\"form\"}");
        GatewayContext formCtx = context(form);
        parser().prepare(formCtx);
        assertFalse(formCtx.isJsonBody());
        assertEquals("test.echo", formCtx.getApiName());
        assertEquals("form", formCtx.getParams().get("name"));

        MockHttpServletRequest query = new MockHttpServletRequest();
        query.setMethod("GET");
        query.setContentType("text/plain");
        query.addParameter("method", "test.echo");
        query.addParameter("params", "{\"name\":\"query\"}");
        GatewayContext queryCtx = context(query);
        parser().prepare(queryCtx);
        assertFalse(queryCtx.isJsonBody());
        assertNull(queryCtx.getRawBody());
        assertEquals("test.echo", queryCtx.getApiName());
        assertEquals("query", queryCtx.getParams().get("name"));
    }

    @Test
    public void jsonBodyTakesPrecedenceOverQueryParameters() {
        MockHttpServletRequest request = jsonRequest("application/json",
                "{\"method\":\"body.api\",\"params\":{\"source\":\"body\"}}");
        request.addParameter("method", "query.api");
        request.addParameter("params", "{\"source\":\"query\"}");
        GatewayContext ctx = context(request);

        parser().prepare(ctx);

        assertTrue(ctx.isJsonBody());
        assertEquals("body.api", ctx.getApiName());
        assertEquals("body", ctx.getParams().get("source"));
        assertNull(ctx.getRawParams());
    }

    @Test
    public void enforcesMaxBodyBytesAtExactBoundary() {
        int max = 80;
        RequestBodyParser bounded = new RequestBodyParser(max, gson);

        GatewayContext exactCtx = context(jsonRequest("application/json", jsonBodyOfByteLength(max)));
        bounded.prepare(exactCtx);
        assertTrue(exactCtx.isJsonBody());
        assertEquals(max, exactCtx.getRawBody().getBytes(StandardCharsets.UTF_8).length);
        assertFalse(((String) exactCtx.getParams().get("p")).isEmpty());

        GatewayContext tooLargeCtx = context(jsonRequest("application/json", jsonBodyOfByteLength(max + 1)));
        GatewayException ex = expectGatewayException(bounded, tooLargeCtx);
        assertEquals(ErrorCode.PAYLOAD_TOO_LARGE, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("80"));
        assertFalse(tooLargeCtx.isJsonBody());
    }
}
