package org.hrf.gateway.core.invoke;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.GatewayException;
import org.hrf.gateway.model.InvokeType;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class HttpRemoteInvokerTest {

    private HttpServer server;
    private String baseUrl;

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @After
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private GatewayContext context() {
        GatewayContext ctx = new GatewayContext(new MockHttpServletRequest(), new MockHttpServletResponse(), "req-1");
        ctx.setApiName("remote.echo");
        ctx.getParams().put("name", "world");
        return ctx;
    }

    private ApiDefinition definition(String path) {
        ApiDefinition def = new ApiDefinition("remote.echo");
        def.setInvokeType(InvokeType.REMOTE_HTTP);
        def.setRemoteUrls(Collections.singletonList(baseUrl + path));
        def.setRemoteConnectTimeoutMs(1000L);
        def.setRemoteReadTimeoutMs(2000L);
        def.setTimeoutMs(3000L);
        return def;
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        OutputStream out = exchange.getResponseBody();
        out.write(bytes);
        out.close();
    }

    @Test
    public void invokesRemoteHttpAndUnwrapsEnvelope() throws Exception {
        server.createContext("/echo", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                byte[] body = readAll(exchange);
                String requestBody = new String(body, StandardCharsets.UTF_8);
                assertTrue(requestBody.contains("\"api\":\"remote.echo\""));
                assertTrue(requestBody.contains("\"name\":\"world\""));
                respond(exchange, 200, "{\"code\":\"200\",\"message\":\"ok\",\"data\":{\"echo\":true,\"name\":\"world\"}}");
            }
        });
        server.start();

        Object result = new HttpRemoteInvoker().invoke(definition("/echo"), context());
        assertTrue(result instanceof JsonElement);
        JsonObject obj = ((JsonElement) result).getAsJsonObject();
        assertTrue(obj.get("echo").getAsBoolean());
        assertEquals("world", obj.get("name").getAsString());
    }

    @Test
    public void retriesAfterFailureAndCanLoadBalance() throws Exception {
        final AtomicInteger calls = new AtomicInteger();
        server.createContext("/flaky", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                readAll(exchange);
                if (calls.incrementAndGet() == 1) {
                    respond(exchange, 500, "{\"error\":\"boom\"}");
                } else {
                    respond(exchange, 200, "{\"result\":\"retry-ok\"}");
                }
            }
        });
        server.createContext("/other", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                readAll(exchange);
                respond(exchange, 200, "{\"result\":\"other\"}");
            }
        });
        server.start();

        ApiDefinition def = new ApiDefinition("remote.echo");
        def.setInvokeType(InvokeType.REMOTE_HTTP);
        def.setRemoteUrls(Arrays.asList(baseUrl + "/flaky", baseUrl + "/other"));
        def.setRemoteRetries(1);
        def.setRemoteConnectTimeoutMs(1000L);
        def.setRemoteReadTimeoutMs(2000L);
        def.setTimeoutMs(3000L);

        Object result = new HttpRemoteInvoker().invoke(def, context());
        JsonObject obj = ((JsonElement) result).getAsJsonObject();
        assertTrue(calls.get() >= 1);
        assertTrue(obj.has("result"));
    }

    @Test
    public void circuitBreakerOpensAfterThreshold() throws Exception {
        final AtomicInteger calls = new AtomicInteger();
        server.createContext("/down", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                readAll(exchange);
                calls.incrementAndGet();
                respond(exchange, 500, "down");
            }
        });
        server.start();

        ApiDefinition def = definition("/down");
        def.setRemoteRetries(0);
        def.setCircuitBreakerFailures(1);
        def.setCircuitBreakerResetMs(60000L);
        HttpRemoteInvoker invoker = new HttpRemoteInvoker();

        try {
            invoker.invoke(def, context());
            fail("expected failure");
        } catch (GatewayException e) {
            assertEquals(ErrorCode.SERVICE_UNAVAILABLE, e.getErrorCode());
        }
        assertEquals(1, calls.get());
        try {
            invoker.invoke(def, context());
            fail("expected circuit open failure");
        } catch (GatewayException e) {
            assertEquals(ErrorCode.SERVICE_UNAVAILABLE, e.getErrorCode());
            assertTrue(e.getMessage().contains("circuit open"));
        }
        assertEquals(1, calls.get());
    }

    @Test
    public void missingRemoteUrlGives503() throws Exception {
        ApiDefinition def = new ApiDefinition("remote.empty");
        def.setInvokeType(InvokeType.REMOTE_HTTP);
        try {
            new HttpRemoteInvoker().invoke(def, context());
            fail("expected failure");
        } catch (GatewayException e) {
            assertEquals(ErrorCode.SERVICE_UNAVAILABLE, e.getErrorCode());
        }
    }

    private static byte[] readAll(HttpExchange exchange) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int read;
        while ((read = exchange.getRequestBody().read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }
}
