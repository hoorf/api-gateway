package org.hrf.gateway.core.invoke;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.GatewayException;
import org.hrf.gateway.spi.Invoker;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Working remote HTTP invoker example built on {@link HttpURLConnection}:
 * round-robin load balancing across {@code remoteUrls}, timeout, retry and a
 * simple per-URL circuit breaker.
 *
 * <p>Request: JSON {@code {"api":..., "params":..., "requestId":..., "appId":...}}
 * for POST/PUT/PATCH, or query parameters for GET. Response: raw JSON result or
 * a {@code {"code":"200","data":...}} envelope which is unwrapped.</p>
 */
public class HttpRemoteInvoker implements Invoker {

    private final Gson gson;
    private final AtomicInteger roundRobin = new AtomicInteger();
    private final ConcurrentHashMap<String, CircuitState> circuits = new ConcurrentHashMap<String, CircuitState>();

    public HttpRemoteInvoker() {
        this(new Gson());
    }

    public HttpRemoteInvoker(Gson gson) {
        this.gson = gson == null ? new Gson() : gson;
    }

    @Override
    public Object invoke(ApiDefinition definition, GatewayContext context) throws Exception {
        List<String> urls = definition.getRemoteUrls();
        if (urls == null || urls.isEmpty()) {
            throw new GatewayException(ErrorCode.SERVICE_UNAVAILABLE, "no remote url configured for api " + definition.getApiName());
        }
        int attempts = Math.max(1, definition.getRemoteRetries() + 1);
        Exception last = null;
        for (int attempt = 0; attempt < attempts; attempt++) {
            String url = nextUrl(urls);
            CircuitState circuit = circuitFor(url);
            if (circuit.isOpen()) {
                last = new IOException("circuit open for " + url);
                continue;
            }
            try {
                Object result = doInvoke(url, definition, context);
                circuit.onSuccess();
                return result;
            } catch (Exception e) {
                circuit.onFailure(definition.getCircuitBreakerFailures(), definition.getCircuitBreakerResetMs());
                last = e;
            }
        }
        throw new GatewayException(ErrorCode.SERVICE_UNAVAILABLE,
                "remote invocation failed for api " + definition.getApiName()
                        + (last == null ? "" : ": " + last.getMessage()), last);
    }

    private String nextUrl(List<String> urls) {
        int index = Math.abs(roundRobin.getAndIncrement() % urls.size());
        return urls.get(index);
    }

    private CircuitState circuitFor(String url) {
        CircuitState state = circuits.get(url);
        if (state == null) {
            CircuitState created = new CircuitState();
            CircuitState existing = circuits.putIfAbsent(url, created);
            state = existing == null ? created : existing;
        }
        return state;
    }

    private Object doInvoke(String url, ApiDefinition definition, GatewayContext context) throws IOException {
        String method = definition.getRemoteMethod() == null || definition.getRemoteMethod().isEmpty()
                ? "POST" : definition.getRemoteMethod().toUpperCase();
        Map<String, Object> payload = new LinkedHashMap<String, Object>();
        payload.put("api", definition.getApiName());
        payload.put("params", context.getParams());
        payload.put("requestId", context.getRequestId());
        payload.put("appId", context.getAppId());

        String target = url;
        HttpURLConnection connection = null;
        try {
            if ("GET".equals(method)) {
                String query = "api=" + URLEncoder.encode(definition.getApiName(), "UTF-8")
                        + "&params=" + URLEncoder.encode(gson.toJson(context.getParams()), "UTF-8");
                target = url + (url.contains("?") ? "&" : "?") + query;
            }
            connection = (HttpURLConnection) new URL(target).openConnection();
            connection.setRequestMethod(method);
            // Headers and timeouts must be configured before the connection is
            // opened by getOutputStream()/getResponseCode().
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("X-Gateway-Request-Id", context.getRequestId());
            connection.setConnectTimeout((int) Math.max(1L, definition.getRemoteConnectTimeoutMs()));
            int readTimeout = (int) Math.max(1L, definition.getRemoteReadTimeoutMs());
            if (definition.getTimeoutMs() > 0L) {
                readTimeout = (int) Math.min(readTimeout, Math.max(1L, definition.getTimeoutMs()));
            }
            connection.setReadTimeout(readTimeout);
            if (!"GET".equals(method)) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                byte[] body = gson.toJson(payload).getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(body.length);
                OutputStream out = connection.getOutputStream();
                try {
                    out.write(body);
                    out.flush();
                } finally {
                    out.close();
                }
            }

            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String body = stream == null ? "" : readBody(stream);
            if (status < 200 || status >= 300) {
                throw new IOException("remote returned HTTP " + status + (body.isEmpty() ? "" : ": " + body));
            }
            if (body.trim().isEmpty()) {
                return null;
            }
            JsonElement element = new JsonParser().parse(body);
            if (element.isJsonObject()) {
                JsonObject obj = element.getAsJsonObject();
                if (obj.has("code") && obj.has("data")) {
                    String code = obj.get("code").isJsonNull() ? "" : obj.get("code").getAsString();
                    if (!"200".equals(code)) {
                        String message = obj.has("message") && !obj.get("message").isJsonNull()
                                ? obj.get("message").getAsString() : "remote api returned code " + code;
                        throw new GatewayException(ErrorCode.SERVICE_UNAVAILABLE, message);
                    }
                    return obj.get("data");
                }
            }
            return element;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String readBody(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    private static final class CircuitState {
        private int failures;
        private long openUntil;

        synchronized boolean isOpen() {
            return System.currentTimeMillis() < openUntil;
        }

        synchronized void onSuccess() {
            failures = 0;
            openUntil = 0L;
        }

        synchronized void onFailure(int threshold, long resetMillis) {
            failures++;
            if (threshold > 0 && failures >= threshold) {
                openUntil = System.currentTimeMillis() + Math.max(0L, resetMillis);
                failures = 0;
            }
        }
    }
}
