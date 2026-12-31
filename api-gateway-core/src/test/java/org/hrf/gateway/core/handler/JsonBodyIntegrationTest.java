package org.hrf.gateway.core.handler;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.hrf.Authentication;
import org.hrf.gateway.core.GatewayComponents;
import org.hrf.gateway.core.GatewayEngine;
import org.hrf.gateway.core.annotation.MappingApi;
import org.hrf.gateway.core.auth.HmacSignatureUtil;
import org.hrf.gateway.core.config.GatewayProperties;
import org.hrf.gateway.core.config.RuleConfigLoader;
import org.hrf.gateway.core.invoke.LocalSpringInvoker;
import org.hrf.gateway.model.AccessRecord;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.AuthResult;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.MetricsSnapshot;
import org.hrf.gateway.model.RequestOutcome;
import org.hrf.gateway.spi.AppCredential;
import org.hrf.gateway.spi.ConcurrencyLimiter;
import org.hrf.gateway.spi.ConcurrencyPermit;
import org.hrf.gateway.spi.CredentialStore;
import org.hrf.gateway.spi.Invoker;
import org.hrf.gateway.spi.MetricsCollector;
import org.hrf.gateway.spi.NonceStore;
import org.hrf.gateway.spi.QuotaCounter;
import org.hrf.gateway.spi.QuotaResult;
import org.hrf.gateway.spi.RateLimitResult;
import org.hrf.gateway.spi.RateLimiter;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.servlet.ServletInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class JsonBodyIntegrationTest {

    private org.springframework.context.annotation.AnnotationConfigApplicationContext springContext;
    private final List<GatewayEngine> engines = new ArrayList<GatewayEngine>();

    @Before
    public void setUp() {
        springContext = new org.springframework.context.annotation.AnnotationConfigApplicationContext(TestApiConfig.class);
    }

    @After
    public void tearDown() {
        for (GatewayEngine engine : engines) {
            engine.close();
        }
        engines.clear();
        if (springContext != null) {
            springContext.close();
        }
    }

    private GatewayEngine createEngine(MockEnvironment environment, GatewayProperties properties,
                                       GatewayComponents components) {
        GatewayEngine engine = GatewayEngine.create(springContext, environment, properties, components);
        engine.ensureInitialized();
        engines.add(engine);
        return engine;
    }

    private GatewayEngine defaultEngine() {
        return createEngine(new MockEnvironment(), new GatewayProperties(), null);
    }

    private static MockHttpServletRequest jsonPost(String contentType, String body) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod("POST");
        request.setRequestURI("/api");
        if (contentType != null) {
            request.setContentType(contentType);
        }
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private static MockHttpServletRequest jsonPost(String body) {
        return jsonPost("application/json; charset=UTF-8", body);
    }

    private static MockHttpServletRequest legacyGet(String method, String paramsJson) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod("GET");
        request.setRequestURI("/api");
        request.addParameter("method", method);
        if (paramsJson != null) {
            request.addParameter("params", paramsJson);
        }
        return request;
    }

    private static CallResult call(GatewayEngine engine, MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        engine.handle(request, response);
        String body = response.getContentAsString();
        JsonElement parsed = new JsonParser().parse(body);
        assertTrue("response is not a JSON object: " + body, parsed.isJsonObject());
        return new CallResult(response, parsed.getAsJsonObject());
    }

    private static String jsonBodyWithByteLength(String base, int byteLength) {
        StringBuilder sb = new StringBuilder(base);
        while (sb.toString().getBytes(StandardCharsets.UTF_8).length < byteLength) {
            sb.append(' ');
        }
        assertEquals(byteLength, sb.toString().getBytes(StandardCharsets.UTF_8).length);
        return sb.toString();
    }

    private static String signHeaders(MockHttpServletRequest request, String secret, String appId,
                                      String timestamp, String nonce, String method, String signedRawBody) {
        String signature = HmacSignatureUtil.sign(secret, appId, timestamp, nonce, method, signedRawBody);
        request.addHeader(HmacSignatureUtil.HEADER_APP_ID, appId);
        request.addHeader(HmacSignatureUtil.HEADER_TIMESTAMP, timestamp);
        request.addHeader(HmacSignatureUtil.HEADER_NONCE, nonce);
        request.addHeader(HmacSignatureUtil.HEADER_SIGNATURE, signature);
        return signature;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        OutputStream out = exchange.getResponseBody();
        try {
            out.write(bytes);
        } finally {
            out.close();
        }
    }

    @Test
    public void jsonBodySuccessAcrossSupportedApplicationJsonContentTypes() throws Exception {
        GatewayEngine engine = defaultEngine();
        String[][] cases = {
                {"application/json; charset=UTF-8",
                        "{\"method\":\"test.echo\",\"params\":{\"name\":\"world\"}}", "echo:world"},
                {"APPLICATION/JSON; charset=utf-8",
                        "{\"method\":\"test.add\",\"params\":{\"a\":3,\"b\":4}}", "7"},
                {"application/vnd.test+json",
                        "{\"method\":\"test.echo\",\"params\":{\"name\":\"vendor\"}}", "echo:vendor"}
        };
        for (String[] testCase : cases) {
            CallResult result = call(engine, jsonPost(testCase[0], testCase[1]));

            assertEquals(testCase[0], 200, result.status());
            assertEquals(testCase[0], "200", result.code());
            assertEquals(testCase[0], testCase[2], result.dataString());
            assertNotNull(testCase[0], result.requestId());
            assertFalse(testCase[0], result.requestId().isEmpty());
            assertEquals(testCase[0], result.requestId(),
                    result.response.getHeader("X-Request-Id"));
            assertTrue(testCase[0], result.response.getContentType().toLowerCase().contains("application/json"));
        }
    }

    @Test
    public void paramsOmittedAndNullAreEquivalentEmptyAndValuesBind() throws Exception {
        GatewayEngine engine = defaultEngine();

        assertEquals("pong", call(engine, jsonPost("{\"method\":\"test.ping\"}")).dataString());
        assertEquals("pong", call(engine, jsonPost("{\"method\":\"test.ping\",\"params\":null}")).dataString());
        assertEquals("7", call(engine, jsonPost(
                "{\"method\":\"test.add\",\"params\":{\"a\":3,\"b\":4}}")).dataString());
        assertEquals("active=true", call(engine, jsonPost(
                "{\"method\":\"test.flag\",\"params\":{\"active\":true}}")).dataString());
        assertEquals("map:list:2.0:v:a", call(engine, jsonPost(
                "{\"method\":\"test.payload\",\"params\":{\"payload\":{\"count\":2,"
                        + "\"nested\":{\"k\":\"v\"},\"items\":[\"a\",\"b\"]}}}")).dataString());
    }

    @Test
    public void jsonBodyTakesPrecedenceOverQueryAndLegacyCallsStillWork() throws Exception {
        GatewayEngine engine = defaultEngine();

        MockHttpServletRequest precedence = jsonPost(
                "{\"method\":\"test.echo\",\"params\":{\"name\":\"body\"}}");
        precedence.addParameter("method", "test.add");
        precedence.addParameter("params", "{\"a\":1,\"b\":2}");
        CallResult bodyResult = call(engine, precedence);
        assertEquals(200, bodyResult.status());
        assertEquals("echo:body", bodyResult.dataString());

        CallResult queryResult = call(engine, legacyGet("test.echo", "{\"name\":\"query\"}"));
        assertEquals(200, queryResult.status());
        assertEquals("echo:query", queryResult.dataString());

        MockHttpServletRequest noContentType = new MockHttpServletRequest();
        noContentType.setMethod("POST");
        noContentType.setRequestURI("/api");
        noContentType.setContent("{\"ignored\":true}".getBytes(StandardCharsets.UTF_8));
        noContentType.addParameter("method", "test.echo");
        noContentType.addParameter("params", "{\"name\":\"no-content-type\"}");
        CallResult noContentTypeResult = call(engine, noContentType);
        assertEquals(200, noContentTypeResult.status());
        assertEquals("echo:no-content-type", noContentTypeResult.dataString());

        MockHttpServletRequest form = new MockHttpServletRequest();
        form.setMethod("POST");
        form.setRequestURI("/api");
        form.setContentType("application/x-www-form-urlencoded; charset=UTF-8");
        form.addParameter("method", "test.echo");
        form.addParameter("params", "{\"name\":\"form\"}");
        CallResult formResult = call(engine, form);
        assertEquals(200, formResult.status());
        assertEquals("echo:form", formResult.dataString());
    }

    @Test
    public void schemaErrorsReturn400AndRecordSingleParamErrorMetric() throws Exception {
        RecordingMetricsCollector metrics = new RecordingMetricsCollector();
        GatewayEngine engine = createEngine(new MockEnvironment(), new GatewayProperties(),
                GatewayComponents.builder().metricsCollector(metrics).build());
        String[] invalidBodies = {
                "",
                "{",
                "[]",
                "\"str\"",
                "{}",
                "{\"method\":123}",
                "{\"method\":\"   \"}",
                "{\"method\":\"test.echo\",\"params\":[]}"
        };
        for (String body : invalidBodies) {
            CallResult result = call(engine, jsonPost("application/json", body));
            assertEquals(body, 400, result.status());
            assertEquals(body, "400", result.code());
            assertNotNull(body, result.requestId());
            assertFalse(body, result.requestId().isEmpty());
            assertEquals(body, result.requestId(), result.response.getHeader("X-Request-Id"));
        }

        assertEquals(invalidBodies.length, metrics.started.get());
        assertEquals(invalidBodies.length, metrics.completed.size());
        assertEquals(0, metrics.active.get());
        for (AccessRecord record : metrics.completed) {
            assertEquals(RequestOutcome.PARAM_ERROR, record.getOutcome());
            assertEquals(400, record.getStatusCode());
            assertNotNull(record.getRequestId());
        }
    }

    @Test
    public void maxBodyBytesBoundaryAndContentLengthPrecheck() throws Exception {
        GatewayProperties props = new GatewayProperties();
        props.getHttp().setMaxBodyBytes(80L);
        RecordingMetricsCollector metrics = new RecordingMetricsCollector();
        GatewayEngine engine = createEngine(new MockEnvironment(), props,
                GatewayComponents.builder().metricsCollector(metrics).build());

        String exact = jsonBodyWithByteLength("{\"method\":\"test.ping\"}", 80);
        CallResult exactResult = call(engine, jsonPost("application/json; charset=UTF-8", exact));
        assertEquals(200, exactResult.status());
        assertEquals("pong", exactResult.dataString());

        String tooLarge = jsonBodyWithByteLength("{\"method\":\"test.ping\"}", 81);
        CallResult tooLargeResult = call(engine, jsonPost("application/json; charset=UTF-8", tooLarge));
        assertEquals(413, tooLargeResult.status());
        assertEquals("413", tooLargeResult.code());
        assertTrue(tooLargeResult.message().contains("80"));
        assertNotNull(tooLargeResult.response.getHeader("X-Request-Id"));

        CountingLengthRequest prechecked = new CountingLengthRequest(81L);
        prechecked.setMethod("POST");
        prechecked.setRequestURI("/api");
        prechecked.setContentType("application/json; charset=UTF-8");
        prechecked.setContent("{\"method\":\"test.echo\",\"params\":{\"name\":\"never-read\"}}"
                .getBytes(StandardCharsets.UTF_8));
        CallResult precheckedResult = call(engine, prechecked);
        assertEquals(413, precheckedResult.status());
        assertEquals("413", precheckedResult.code());
        assertEquals("body must not be read when Content-Length is over the limit", 0, prechecked.inputStreamCalls);

        assertEquals(3, metrics.started.get());
        assertEquals(3, metrics.completed.size());
        assertEquals(0, metrics.active.get());
        assertEquals(RequestOutcome.SUCCESS, metrics.completed.get(0).getOutcome());
        assertEquals(RequestOutcome.PARAM_ERROR, metrics.completed.get(1).getOutcome());
        assertEquals(413, metrics.completed.get(1).getStatusCode());
        assertEquals(RequestOutcome.PARAM_ERROR, metrics.completed.get(2).getOutcome());
        assertEquals(413, metrics.completed.get(2).getStatusCode());
    }

    @Test
    public void unsupportedMediaTypesReturn415() throws Exception {
        GatewayEngine engine = defaultEngine();

        CallResult textPlain = call(engine, jsonPost("text/plain", "{\"method\":\"test.echo\"}"));
        assertEquals(415, textPlain.status());
        assertEquals("415", textPlain.code());
        assertTrue(textPlain.message().contains("unsupported content type"));
        assertNotNull(textPlain.response.getHeader("X-Request-Id"));

        CallResult gbk = call(engine, jsonPost("application/json; charset=GBK",
                "{\"method\":\"test.echo\",\"params\":{\"name\":\"x\"}}"));
        assertEquals(415, gbk.status());
        assertEquals("415", gbk.code());
        assertTrue(gbk.message().contains("charset"));

        CallResult xml = call(engine, jsonPost("application/xml", "<method>test.echo</method>"));
        assertEquals(415, xml.status());
        assertEquals("415", xml.code());
        assertTrue(xml.message().contains("unsupported content type"));
    }

    @Test
    public void errorsSkipRouteAuthLimitsInvokerAndConserveMetricsAndConcurrency() throws Exception {
        RecordingAuthentication authentication = new RecordingAuthentication();
        RecordingCredentialStore credentialStore = new RecordingCredentialStore();
        RecordingMetricsCollector metrics = new RecordingMetricsCollector();
        RecordingNonceStore nonceStore = new RecordingNonceStore();
        RecordingRateLimiter rateLimiter = new RecordingRateLimiter();
        RecordingQuotaCounter quotaCounter = new RecordingQuotaCounter();
        RecordingConcurrencyLimiter concurrencyLimiter = new RecordingConcurrencyLimiter();
        RecordingInvoker invoker = new RecordingInvoker(
                new LocalSpringInvoker(new GsonBuilder().serializeNulls().create()));

        GatewayComponents components = GatewayComponents.builder()
                .invoker(invoker)
                .authentication(authentication)
                .credentialStore(credentialStore)
                .metricsCollector(metrics)
                .nonceStore(nonceStore)
                .rateLimiter(rateLimiter)
                .quotaCounter(quotaCounter)
                .concurrencyLimiter(concurrencyLimiter)
                .build();
        GatewayProperties props = new GatewayProperties();
        props.getAuth().setEnabled(true);
        props.getHttp().setMaxBodyBytes(80L);
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.apis.test.echo.auth", "required")
                .withProperty("gateway.apis.test.echo.qps", "5")
                .withProperty("gateway.apis.test.echo.burst", "5")
                .withProperty("gateway.apis.test.echo.daily-quota", "100")
                .withProperty("gateway.apis.test.echo.max-concurrency", "1");
        GatewayEngine engine = createEngine(env, props, components);

        CallResult valid = call(engine, jsonPost("{\"method\":\"test.echo\",\"params\":{\"name\":\"ok\"}}"));
        assertEquals(200, valid.status());
        assertEquals("echo:ok", valid.dataString());
        assertEquals(1, authentication.calls.get());
        assertEquals(1, rateLimiter.calls.get());
        assertEquals(1, quotaCounter.calls.get());
        assertEquals(1, concurrencyLimiter.acquireCalls.get());
        assertEquals(1, concurrencyLimiter.permits.get(0).releaseCalls.get());
        assertEquals(1, invoker.calls.get());
        assertEquals(1, metrics.started.get());
        assertEquals(1, metrics.completed.size());
        assertEquals(0, metrics.active.get());
        assertEquals(RequestOutcome.SUCCESS, metrics.completed.get(0).getOutcome());

        CallResult badRequest = call(engine, jsonPost("application/json", "{\"method\":\"test.echo\""));
        CallResult tooLarge = call(engine, jsonPost("application/json; charset=UTF-8",
                jsonBodyWithByteLength("{\"method\":\"test.echo\",\"params\":{\"name\":\"ok\"}}", 81)));
        CallResult unsupported = call(engine, jsonPost("text/plain", "{\"method\":\"test.echo\"}"));

        assertEquals(400, badRequest.status());
        assertEquals("400", badRequest.code());
        assertEquals(413, tooLarge.status());
        assertEquals("413", tooLarge.code());
        assertEquals(415, unsupported.status());
        assertEquals("415", unsupported.code());

        assertEquals("pipeline must not run again for 400/413/415", 1, authentication.calls.get());
        assertEquals(1, rateLimiter.calls.get());
        assertEquals(1, quotaCounter.calls.get());
        assertEquals(1, concurrencyLimiter.acquireCalls.get());
        assertEquals(1, concurrencyLimiter.permits.size());
        assertEquals(1, concurrencyLimiter.permits.get(0).releaseCalls.get());
        assertEquals(1, invoker.calls.get());

        assertEquals(4, metrics.started.get());
        assertEquals(4, metrics.completed.size());
        assertEquals(0, metrics.active.get());
        int[] expectedStatuses = {200, 400, 413, 415};
        for (int i = 0; i < expectedStatuses.length; i++) {
            assertEquals(expectedStatuses[i], metrics.completed.get(i).getStatusCode());
            assertEquals(i == 0 ? RequestOutcome.SUCCESS : RequestOutcome.PARAM_ERROR,
                    metrics.completed.get(i).getOutcome());
        }
        assertNotNull(badRequest.response.getHeader("X-Request-Id"));
        assertNotNull(tooLarge.response.getHeader("X-Request-Id"));
        assertNotNull(unsupported.response.getHeader("X-Request-Id"));
    }

    @Test
    public void jsonBodySignatureSucceedsAndTamperedReplayedOrUnsignedRequestsReturn401() throws Exception {
        String secret = "super-secret-123456";
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.auth.apps.app1.secret", secret)
                .withProperty("gateway.apis.test.echo.auth", "required");
        GatewayProperties props = new GatewayProperties();
        props.getAuth().setEnabled(true);
        GatewayEngine engine = createEngine(env, props, null);

        String body = "{\"method\":\"test.echo\",\"params\":{\"name\":\"sig\"}}";
        String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
        String nonce = "json-nonce-1";

        MockHttpServletRequest signed = jsonPost("application/json; charset=UTF-8", body);
        signHeaders(signed, secret, "app1", timestamp, nonce, "test.echo", body);
        CallResult ok = call(engine, signed);
        assertEquals(200, ok.status());
        assertEquals("200", ok.code());
        assertEquals("echo:sig", ok.dataString());

        MockHttpServletRequest replay = jsonPost("application/json; charset=UTF-8", body);
        signHeaders(replay, secret, "app1", timestamp, nonce, "test.echo", body);
        CallResult replayed = call(engine, replay);
        assertEquals(401, replayed.status());
        assertEquals("401", replayed.code());

        String tamperedBody = body + " ";
        MockHttpServletRequest tampered = jsonPost("application/json; charset=UTF-8", tamperedBody);
        signHeaders(tampered, secret, "app1", timestamp, "json-nonce-2", "test.echo", body);
        CallResult tamperedResult = call(engine, tampered);
        assertEquals(401, tamperedResult.status());
        assertEquals("401", tamperedResult.code());

        MockHttpServletRequest unsigned = jsonPost("application/json; charset=UTF-8", body);
        CallResult unsignedResult = call(engine, unsigned);
        assertEquals(401, unsignedResult.status());
        assertEquals("401", unsignedResult.code());
    }

    @Test
    public void optionalAuthAllowsAnonymousJsonBodyRequest() throws Exception {
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.auth.apps.app1.secret", "super-secret-123456")
                .withProperty("gateway.apis.test.echo.auth", "optional");
        GatewayProperties props = new GatewayProperties();
        props.getAuth().setEnabled(true);
        GatewayEngine engine = createEngine(env, props, null);

        CallResult result = call(engine, jsonPost(
                "{\"method\":\"test.echo\",\"params\":{\"name\":\"anonymous\"}}"));

        assertEquals(200, result.status());
        assertEquals("echo:anonymous", result.dataString());
    }

    @Test
    public void remotePostForwardingCarriesParsedEnvelopeApiParamsAppIdAndRequestId() throws Exception {
        final AtomicReference<String> capturedBody = new AtomicReference<String>();
        final AtomicReference<String> capturedContentType = new AtomicReference<String>();
        final AtomicReference<String> capturedRequestIdHeader = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                capturedContentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
                capturedRequestIdHeader.set(exchange.getRequestHeaders().getFirst("X-Gateway-Request-Id"));
                capturedBody.set(readAll(exchange.getRequestBody()));
                respond(exchange, 200, "{\"code\":\"200\",\"data\":{\"remote\":\"ok\"}}");
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            String secret = "remote-secret-123456";
            MockEnvironment env = new MockEnvironment()
                    .withProperty("gateway.auth.apps.app1.secret", secret)
                    .withProperty("gateway.apis.remote.echo.auth", "required")
                    .withProperty("gateway.apis.remote.echo.invoke-type", "remote")
                    .withProperty("gateway.apis.remote.echo.remote-url",
                            "http://127.0.0.1:" + port + "/echo")
                    .withProperty("gateway.apis.remote.echo.remote-method", "POST")
                    .withProperty("gateway.apis.remote.echo.remote-retries", "0");
            GatewayProperties props = new GatewayProperties();
            props.getAuth().setEnabled(true);
            GatewayEngine engine = createEngine(env, props, null);

            String body = "{\"method\":\"remote.echo\",\"params\":{\"id\":\"42\"}}";
            String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
            MockHttpServletRequest request = jsonPost("application/json; charset=UTF-8", body);
            signHeaders(request, secret, "app1", timestamp, "remote-nonce-post-1", "remote.echo", body);

            CallResult result = call(engine, request);

            assertEquals(200, result.status());
            assertEquals("200", result.code());
            assertEquals("ok", result.data().getAsJsonObject().get("remote").getAsString());
            assertNotNull(capturedBody.get());
            JsonObject envelope = new JsonParser().parse(capturedBody.get()).getAsJsonObject();
            assertEquals("remote.echo", envelope.get("api").getAsString());
            assertEquals("42", envelope.getAsJsonObject("params").get("id").getAsString());
            assertEquals("app1", envelope.get("appId").getAsString());
            assertEquals(result.requestId(), envelope.get("requestId").getAsString());
            assertEquals(result.requestId(), capturedRequestIdHeader.get());
            assertNotNull(capturedContentType.get());
            assertTrue(capturedContentType.get().toLowerCase().contains("application/json"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void remoteGetModeEncodesApiAndParamsIntoQuery() throws Exception {
        final AtomicReference<String> capturedRawQuery = new AtomicReference<String>();
        final AtomicReference<String> capturedMethod = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/get", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                capturedRawQuery.set(exchange.getRequestURI().getRawQuery());
                capturedMethod.set(exchange.getRequestMethod());
                respond(exchange, 200, "{\"code\":\"200\",\"data\":{\"remote\":\"get-ok\"}}");
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            String secret = "remote-secret-123456";
            MockEnvironment env = new MockEnvironment()
                    .withProperty("gateway.auth.apps.app1.secret", secret)
                    .withProperty("gateway.apis.remote.get.auth", "required")
                    .withProperty("gateway.apis.remote.get.invoke-type", "remote")
                    .withProperty("gateway.apis.remote.get.remote-url",
                            "http://127.0.0.1:" + port + "/get")
                    .withProperty("gateway.apis.remote.get.remote-method", "GET")
                    .withProperty("gateway.apis.remote.get.remote-retries", "0");
            GatewayProperties props = new GatewayProperties();
            props.getAuth().setEnabled(true);
            GatewayEngine engine = createEngine(env, props, null);

            String body = "{\"method\":\"remote.get\",\"params\":{\"id\":\"42\",\"q\":\"a b\"}}";
            String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
            MockHttpServletRequest request = jsonPost("application/json; charset=UTF-8", body);
            signHeaders(request, secret, "app1", timestamp, "remote-nonce-get-1", "remote.get", body);

            CallResult result = call(engine, request);

            assertEquals(200, result.status());
            assertEquals("get-ok", result.data().getAsJsonObject().get("remote").getAsString());
            assertEquals("GET", capturedMethod.get());
            assertNotNull(capturedRawQuery.get());
            Map<String, String> query = new LinkedHashMap<String, String>();
            for (String pair : capturedRawQuery.get().split("&")) {
                String[] parts = pair.split("=", 2);
                query.put(URLDecoder.decode(parts[0], "UTF-8"),
                        parts.length > 1 ? URLDecoder.decode(parts[1], "UTF-8") : "");
            }
            assertEquals("remote.get", query.get("api"));
            JsonObject forwardedParams = new JsonParser().parse(query.get("params")).getAsJsonObject();
            assertEquals("42", forwardedParams.get("id").getAsString());
            assertEquals("a b", forwardedParams.get("q").getAsString());
        } finally {
            server.stop(0);
        }
    }

    @Test
    public void nonPositiveMaxBodyBytesIsRejectedByConfigLoader() {
        for (long invalid : new long[]{0L, -1L}) {
            GatewayProperties props = new GatewayProperties();
            props.getHttp().setMaxBodyBytes(invalid);
            try {
                new RuleConfigLoader(new MockEnvironment(), props).load();
                fail("expected IllegalArgumentException for " + invalid);
            } catch (IllegalArgumentException e) {
                assertTrue(e.getMessage().contains("gateway.http.max-body-bytes"));
            }
        }
    }

    @Configuration
    static class TestApiConfig {
        @Bean
        public TestApiService testApiService() {
            return new TestApiService();
        }
    }

    public static class TestApiService {

        @MappingApi("test.echo")
        public String echo(String name) {
            return "echo:" + name;
        }

        @MappingApi("test.add")
        public int add(int a, int b) {
            return a + b;
        }

        @MappingApi("test.ping")
        public String ping() {
            return "pong";
        }

        @MappingApi("test.flag")
        public String flag(boolean active) {
            return "active=" + active;
        }

        @MappingApi("test.payload")
        public String payload(Map<String, Object> payload) {
            Object nested = payload.get("nested");
            Object items = payload.get("items");
            Object nestedValue = nested instanceof Map ? ((Map<?, ?>) nested).get("k") : "none";
            Object firstItem = items instanceof List && !((List<?>) items).isEmpty()
                    ? ((List<?>) items).get(0) : "none";
            return (nested instanceof Map ? "map" : "not-map") + ":"
                    + (items instanceof List ? "list" : "not-list") + ":"
                    + payload.get("count") + ":" + nestedValue + ":" + firstItem;
        }
    }

    private static final class CallResult {
        private final MockHttpServletResponse response;
        private final JsonObject json;

        private CallResult(MockHttpServletResponse response, JsonObject json) {
            this.response = response;
            this.json = json;
        }

        private int status() {
            return response.getStatus();
        }

        private String code() {
            return json.get("code").getAsString();
        }

        private String message() {
            JsonElement message = json.get("message");
            return message == null || message.isJsonNull() ? "" : message.getAsString();
        }

        private JsonElement data() {
            return json.get("data");
        }

        private String dataString() {
            JsonElement data = json.get("data");
            return data == null || data.isJsonNull() ? null : data.getAsString();
        }

        private String requestId() {
            return json.get("requestId").getAsString();
        }
    }

    private static final class CountingLengthRequest extends MockHttpServletRequest {
        private final long declaredLength;
        private int inputStreamCalls;

        private CountingLengthRequest(long declaredLength) {
            this.declaredLength = declaredLength;
        }

        @Override
        public long getContentLengthLong() {
            return declaredLength;
        }

        @Override
        public ServletInputStream getInputStream() {
            inputStreamCalls++;
            return super.getInputStream();
        }
    }

    private static final class RecordingMetricsCollector implements MetricsCollector {
        private final AtomicInteger started = new AtomicInteger();
        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger stopCalls = new AtomicInteger();
        private final List<AccessRecord> completed = Collections.synchronizedList(new ArrayList<AccessRecord>());

        @Override
        public void requestStarted() {
            started.incrementAndGet();
            active.incrementAndGet();
        }

        @Override
        public void requestCompleted(AccessRecord record) {
            completed.add(record);
            active.decrementAndGet();
        }

        @Override
        public MetricsSnapshot snapshot(int windowSeconds) {
            return new MetricsSnapshot();
        }

        @Override
        public List<AccessRecord> recentLogs(int limit) {
            return new ArrayList<AccessRecord>(completed);
        }

        @Override
        public void stop() {
            stopCalls.incrementAndGet();
        }
    }

    private static final class RecordingAuthentication implements Authentication {
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public AuthResult authenticate(GatewayContext ctx) {
            calls.incrementAndGet();
            return AuthResult.success("app-1");
        }
    }

    private static final class RecordingCredentialStore implements CredentialStore {
        private final AtomicInteger getCalls = new AtomicInteger();

        @Override
        public AppCredential get(String appId) {
            getCalls.incrementAndGet();
            return new AppCredential(appId, "store-secret-123456");
        }
    }

    private static final class RecordingNonceStore implements NonceStore {
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public boolean saveIfAbsent(String key, Duration ttl) {
            calls.incrementAndGet();
            return true;
        }
    }

    private static final class RecordingRateLimiter implements RateLimiter {
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public RateLimitResult tryAcquire(String key, long qps, long burst) {
            calls.incrementAndGet();
            return new RateLimitResult(true, qps, Math.max(0L, burst - 1L), 1L, 0L);
        }
    }

    private static final class RecordingQuotaCounter implements QuotaCounter {
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public QuotaResult tryConsume(String key, long limit, long ttlSeconds) {
            calls.incrementAndGet();
            return new QuotaResult(true, limit, 1L, Math.max(0L, limit - 1L), ttlSeconds);
        }
    }

    private static final class RecordingConcurrencyLimiter implements ConcurrencyLimiter {
        private final AtomicInteger acquireCalls = new AtomicInteger();
        private final List<RecordingPermit> permits = new ArrayList<RecordingPermit>();

        @Override
        public ConcurrencyPermit tryAcquire(String key, int limit, long waitTimeoutMs) {
            acquireCalls.incrementAndGet();
            RecordingPermit permit = new RecordingPermit();
            permits.add(permit);
            return permit;
        }
    }

    private static final class RecordingPermit implements ConcurrencyPermit {
        private final AtomicInteger releaseCalls = new AtomicInteger();
        private volatile boolean released;

        @Override
        public void release() {
            releaseCalls.incrementAndGet();
            released = true;
        }

        @Override
        public boolean isReleased() {
            return released;
        }
    }

    private static final class RecordingInvoker implements Invoker {
        private final Invoker delegate;
        private final AtomicInteger calls = new AtomicInteger();

        private RecordingInvoker(Invoker delegate) {
            this.delegate = delegate;
        }

        @Override
        public Object invoke(ApiDefinition definition, GatewayContext context) throws Exception {
            calls.incrementAndGet();
            return delegate.invoke(definition, context);
        }
    }
}
