package org.hrf.gateway.core.admin;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.gateway.core.auth.DynamicCredentialStore;
import org.hrf.gateway.core.config.AdminSettings;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.core.metrics.InMemoryMetricsCollector;
import org.hrf.gateway.spi.AppCredential;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CredentialAdminServletTest {

    private static final String ADMIN_TOKEN = "admin-token-for-tests";
    private static final String JSON_UTF8 = "application/json; charset=UTF-8";

    private DynamicCredentialStore store;
    private CredentialAdminService service;
    private GatewaySettings settings;
    private SettingsHolder holder;
    private InMemoryMetricsCollector collector;
    private AtomicBoolean refreshed;
    private GatewayAdminServlet servlet;

    @Before
    public void setUp() {
        store = new DynamicCredentialStore();
        service = new CredentialAdminService(store, new NoopAuditSink(), 16);
        settings = new GatewaySettings();
        AdminSettings admin = new AdminSettings();
        admin.setEnabled(true);
        admin.setToken(ADMIN_TOKEN);
        settings.setAdmin(admin);
        holder = new SettingsHolder(settings);
        collector = new InMemoryMetricsCollector();
        refreshed = new AtomicBoolean(false);
        servlet = new GatewayAdminServlet(holder, collector, new Runnable() {
            @Override
            public void run() {
                refreshed.set(true);
            }
        }, service);
    }

    @After
    public void tearDown() {
        collector.stop();
    }

    private MockHttpServletResponse call(String method, String path, String query, String token,
                                         String contentType, String body, String remoteIp) throws Exception {
        return call(servlet, method, path, query, token, contentType, body, remoteIp);
    }

    private MockHttpServletResponse call(GatewayAdminServlet target, String method, String path, String query,
                                         String token, String contentType, String body, String remoteIp)
            throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setMethod(method);
        req.setPathInfo(path);
        req.setRemoteAddr(remoteIp == null ? "127.0.0.1" : remoteIp);
        if (query != null) {
            req.setQueryString(query);
            for (String pair : query.split("&")) {
                String[] parts = pair.split("=", 2);
                String name = URLDecoder.decode(parts[0], "UTF-8");
                String value = parts.length > 1 ? URLDecoder.decode(parts[1], "UTF-8") : "";
                req.setParameter(name, value);
            }
        }
        if (token != null) {
            req.addHeader("X-Admin-Token", token);
        }
        if (contentType != null) {
            req.setContentType(contentType);
        }
        if (body != null) {
            req.setContent(body.getBytes(StandardCharsets.UTF_8));
        }
        MockHttpServletResponse resp = new MockHttpServletResponse();
        target.service(req, resp);
        return resp;
    }

    private MockHttpServletResponse get(String pathWithQuery, String token, String remoteIp) throws Exception {
        String path = pathWithQuery;
        String query = null;
        int q = pathWithQuery.indexOf('?');
        if (q >= 0) {
            path = pathWithQuery.substring(0, q);
            query = pathWithQuery.substring(q + 1);
        }
        return call("GET", path, query, token, null, null, remoteIp);
    }

    private static JsonObject parse(MockHttpServletResponse resp) throws Exception {
        return new JsonParser().parse(resp.getContentAsString()).getAsJsonObject();
    }

    private static JsonObject assertSuccess(MockHttpServletResponse resp) throws Exception {
        assertEquals(200, resp.getStatus());
        JsonObject root = parse(resp);
        assertEquals("200", root.get("code").getAsString());
        assertNotNull(root.get("requestId").getAsString());
        assertFalse(root.get("requestId").getAsString().isEmpty());
        return root;
    }

    private static void assertError(MockHttpServletResponse resp, int status, String messagePart) throws Exception {
        assertEquals(status, resp.getStatus());
        JsonObject root = parse(resp);
        assertEquals(String.valueOf(status), root.get("code").getAsString());
        JsonElement data = root.get("data");
        assertTrue(data == null || data.isJsonNull());
        assertNotNull(root.get("message").getAsString());
        assertTrue("message should contain '" + messagePart + "' but was '"
                        + root.get("message").getAsString() + "'",
                root.get("message").getAsString().contains(messagePart));
    }

    private static JsonObject dataObject(JsonObject root) {
        return root.getAsJsonObject("data");
    }

    private static void assertNoSecretField(JsonObject view) {
        assertFalse("view must not contain a secret field", view.has("secret"));
        assertTrue(view.has("hasSecret"));
    }

    @Test
    public void adminTokenRequiredForCredentialRoutes() throws Exception {
        String validBody = "{\"appId\":\"app-a\",\"secret\":\"plain-secret-12345678\"}";

        assertError(get("/api/credentials", null, null), 401, "invalid admin token");
        assertError(get("/api/credentials", "wrong-token", null), 401, "invalid admin token");
        assertSuccess(get("/api/credentials?token=" + ADMIN_TOKEN, null, null));
        assertSuccess(get("/api/credentials", ADMIN_TOKEN, null));

        assertError(get("/api/credentials/app-a", null, null), 401, "invalid admin token");
        assertError(get("/api/credentials/app-a", "wrong-token", null), 401, "invalid admin token");

        assertError(call("POST", "/api/credentials", null, null, JSON_UTF8, validBody, null),
                401, "invalid admin token");
        assertError(call("POST", "/api/credentials", null, "wrong-token", JSON_UTF8, validBody, null),
                401, "invalid admin token");
        assertNull("unauthorized create must not mutate the store", store.get("app-a"));

        assertError(call("PUT", "/api/credentials/app-a", null, null, JSON_UTF8,
                "{\"enabled\":false}", null), 401, "invalid admin token");
        assertError(call("POST", "/api/credentials/app-a/rotate", null, null, null, null, null),
                401, "invalid admin token");
        assertError(call("DELETE", "/api/credentials/app-a", null, null, null, null, null),
                401, "invalid admin token");

        // The legacy query token remains accepted for mutations too.
        assertSuccess(call("POST", "/api/credentials", "token=" + ADMIN_TOKEN, null,
                JSON_UTF8, validBody, null));
        assertNotNull(store.get("app-a"));
        assertNull("no-token create must not create app-b", store.get("app-b"));
    }

    @Test
    public void ipAllowlistAndDisabledAdminReturn403And404() throws Exception {
        settings.getAdmin().setIpAllowlist(new LinkedHashSet<String>(Arrays.asList("10.0.0.0/8")));
        assertError(get("/api/credentials", ADMIN_TOKEN, "127.0.0.1"), 403, "ip is not allowed");
        assertError(call("POST", "/api/credentials", null, ADMIN_TOKEN, JSON_UTF8,
                "{\"appId\":\"blocked\",\"secret\":\"blocked-secret-123456\"}", "127.0.0.1"),
                403, "ip is not allowed");
        assertNull(store.get("blocked"));
        assertSuccess(get("/api/credentials", ADMIN_TOKEN, "10.1.2.3"));

        settings.getAdmin().setEnabled(false);
        assertError(get("/api/credentials", ADMIN_TOKEN, "10.1.2.3"), 404, "admin is disabled");
        assertError(get("/api/credentials/app-a", ADMIN_TOKEN, "10.1.2.3"), 404, "admin is disabled");
        assertError(call("POST", "/api/credentials", null, ADMIN_TOKEN, JSON_UTF8,
                "{\"appId\":\"disabled\",\"secret\":\"disabled-secret-123456\"}", "10.1.2.3"),
                404, "admin is disabled");
        assertError(call("PUT", "/api/credentials/app-a", null, ADMIN_TOKEN, JSON_UTF8,
                "{\"enabled\":false}", "10.1.2.3"), 404, "admin is disabled");
        assertError(call("POST", "/api/credentials/app-a/rotate", null, ADMIN_TOKEN, null, null,
                "10.1.2.3"), 404, "admin is disabled");
        assertError(call("DELETE", "/api/credentials/app-a", null, ADMIN_TOKEN, null, null,
                "10.1.2.3"), 404, "admin is disabled");
        assertError(get("/api/overview", ADMIN_TOKEN, "10.1.2.3"), 404, "admin is disabled");
        assertError(call("POST", "/api/reload", null, ADMIN_TOKEN, null, null, "10.1.2.3"),
                404, "admin is disabled");
        assertNull(store.get("disabled"));
    }

    @Test
    public void createReturnsOneTimeSecretAndGetNeverLeaksPlaintextSecret() throws Exception {
        String secret = "plain-super-secret-12345";
        String createBody = "{\"appId\":\"app-a\",\"secret\":\"" + secret + "\","
                + "\"enabled\":true,\"allowedApis\":[\"api.a\",\"api.b\"]}";
        MockHttpServletResponse createResp = call("POST", "/api/credentials", null, ADMIN_TOKEN,
                JSON_UTF8, createBody, null);
        JsonObject createJson = assertSuccess(createResp);
        JsonObject created = dataObject(createJson);
        assertEquals("app-a", created.get("appId").getAsString());
        assertEquals(secret, created.get("secret").getAsString());
        assertEquals(Boolean.TRUE, created.get("enabled").getAsBoolean());
        assertEquals(2, created.getAsJsonArray("allowedApis").size());
        assertEquals(0L, created.get("expiresAt").getAsLong());
        assertEquals("DYNAMIC", created.get("source").getAsString());
        assertEquals("ACTIVE", created.get("status").getAsString());
        assertEquals(Boolean.TRUE, created.get("hasSecret").getAsBoolean());
        assertTrue(created.get("updatedAt").getAsLong() > 0L);

        MockHttpServletResponse listResp = get("/api/credentials", ADMIN_TOKEN, null);
        JsonObject listJson = assertSuccess(listResp);
        String listRaw = listResp.getContentAsString();
        assertFalse("list response must not leak plaintext secret", listRaw.contains(secret));
        assertFalse("list response must not contain a secret field", listRaw.contains("\"secret\":"));
        JsonArray listData = listJson.getAsJsonArray("data");
        assertEquals(1, listData.size());
        JsonObject listItem = listData.get(0).getAsJsonObject();
        assertNoSecretField(listItem);
        assertEquals("app-a", listItem.get("appId").getAsString());
        assertEquals(Boolean.TRUE, listItem.get("hasSecret").getAsBoolean());

        MockHttpServletResponse detailResp = get("/api/credentials/app-a", ADMIN_TOKEN, null);
        JsonObject detailJson = assertSuccess(detailResp);
        String detailRaw = detailResp.getContentAsString();
        assertFalse("detail response must not leak plaintext secret", detailRaw.contains(secret));
        assertFalse("detail response must not contain a secret field", detailRaw.contains("\"secret\":"));
        JsonObject detailData = dataObject(detailJson);
        assertNoSecretField(detailData);
        assertEquals("DYNAMIC", detailData.get("source").getAsString());
        assertEquals("ACTIVE", detailData.get("status").getAsString());

        String revokedListRaw = get("/api/credentials?includeRevoked=true", ADMIN_TOKEN, null)
                .getContentAsString();
        assertFalse(revokedListRaw.contains(secret));
        assertFalse(revokedListRaw.contains("\"secret\":"));

        MockHttpServletResponse autoResp = call("POST", "/api/credentials", null, ADMIN_TOKEN,
                JSON_UTF8, "{\"appId\":\"app-auto\"}", null);
        String autoSecret = dataObject(assertSuccess(autoResp)).get("secret").getAsString();
        assertEquals(43, autoSecret.length());
        assertTrue(autoSecret.matches("[A-Za-z0-9_-]{43}"));
        String afterAutoRaw = get("/api/credentials", ADMIN_TOKEN, null).getContentAsString();
        assertFalse(afterAutoRaw.contains(autoSecret));
        String afterAutoDetailRaw = get("/api/credentials/app-auto", ADMIN_TOKEN, null).getContentAsString();
        assertFalse(afterAutoDetailRaw.contains(autoSecret));

        assertError(get("/api/credentials/missing-app", ADMIN_TOKEN, null), 404, "credential not found");
    }

    @Test
    public void updateRotateDeleteReturnExpectedStatusAndData() throws Exception {
        String initialSecret = "initial-secret-123456";
        assertSuccess(call("POST", "/api/credentials", null, ADMIN_TOKEN, JSON_UTF8,
                "{\"appId\":\"app-b\",\"secret\":\"" + initialSecret
                        + "\",\"allowedApis\":[\"api.a\"]}", null));

        MockHttpServletResponse updateResp = call("PUT", "/api/credentials/app-b", null, ADMIN_TOKEN,
                JSON_UTF8, "{\"enabled\":false,\"allowedApis\":[\"api.b\",\"api.c\"],\"expiresAt\":0}",
                null);
        JsonObject updateJson = assertSuccess(updateResp);
        JsonObject updated = dataObject(updateJson);
        assertEquals("app-b", updated.get("appId").getAsString());
        assertEquals(Boolean.FALSE, updated.get("enabled").getAsBoolean());
        assertEquals(2, updated.getAsJsonArray("allowedApis").size());
        assertEquals("api.b", updated.getAsJsonArray("allowedApis").get(0).getAsString());
        assertEquals("api.c", updated.getAsJsonArray("allowedApis").get(1).getAsString());
        assertEquals(0L, updated.get("expiresAt").getAsLong());
        assertEquals("DYNAMIC", updated.get("source").getAsString());
        assertEquals("DISABLED", updated.get("status").getAsString());
        assertEquals(Boolean.TRUE, updated.get("hasSecret").getAsBoolean());
        assertNoSecretField(updated);
        assertFalse(updateResp.getContentAsString().contains(initialSecret));
        assertFalse(updateResp.getContentAsString().contains("\"secret\":"));
        assertFalse(store.get("app-b").isEnabled());
        assertEquals(initialSecret, store.get("app-b").getSecret());

        MockHttpServletResponse enableResp = call("PUT", "/api/credentials/app-b", null, ADMIN_TOKEN,
                JSON_UTF8, "{\"enabled\":true}", null);
        JsonObject enabled = dataObject(assertSuccess(enableResp));
        assertEquals(Boolean.TRUE, enabled.get("enabled").getAsBoolean());
        assertEquals("ACTIVE", enabled.get("status").getAsString());
        assertEquals(2, enabled.getAsJsonArray("allowedApis").size());

        String rotatedSecret = "rotated-secret-123456";
        MockHttpServletResponse rotateResp = call("POST", "/api/credentials/app-b/rotate", null, ADMIN_TOKEN,
                JSON_UTF8, "{\"secret\":\"" + rotatedSecret + "\"}", null);
        JsonObject rotatedJson = assertSuccess(rotateResp);
        JsonObject rotated = dataObject(rotatedJson);
        assertEquals(rotatedSecret, rotated.get("secret").getAsString());
        assertEquals(Boolean.TRUE, rotated.get("hasSecret").getAsBoolean());
        assertEquals("ACTIVE", rotated.get("status").getAsString());
        assertEquals(2, rotated.getAsJsonArray("allowedApis").size());
        assertEquals(rotatedSecret, store.get("app-b").getSecret());

        MockHttpServletResponse autoRotateResp = call("POST", "/api/credentials/app-b/rotate", null,
                ADMIN_TOKEN, null, null, null);
        JsonObject autoRotated = dataObject(assertSuccess(autoRotateResp));
        String autoSecret = autoRotated.get("secret").getAsString();
        assertEquals(43, autoSecret.length());
        assertFalse(rotatedSecret.equals(autoSecret));
        assertEquals(autoSecret, store.get("app-b").getSecret());

        MockHttpServletResponse deleteResp = call("DELETE", "/api/credentials/app-b", null, ADMIN_TOKEN,
                null, null, null);
        JsonObject deleted = dataObject(assertSuccess(deleteResp));
        assertEquals("app-b", deleted.get("appId").getAsString());
        assertEquals("REVOKED", deleted.get("status").getAsString());
        assertEquals("DYNAMIC", deleted.get("source").getAsString());
        assertEquals(Boolean.FALSE, deleted.get("enabled").getAsBoolean());
        assertEquals(Boolean.FALSE, deleted.get("hasSecret").getAsBoolean());
        assertEquals(0, deleted.getAsJsonArray("allowedApis").size());
        assertEquals(0L, deleted.get("expiresAt").getAsLong());
        assertNoSecretField(deleted);
        assertFalse(deleteResp.getContentAsString().contains(rotatedSecret));
        assertFalse(deleteResp.getContentAsString().contains(autoSecret));
        long deletedUpdatedAt = deleted.get("updatedAt").getAsLong();
        assertNull(store.get("app-b"));

        MockHttpServletResponse deleteAgainResp = call("DELETE", "/api/credentials/app-b", null,
                ADMIN_TOKEN, null, null, null);
        JsonObject deletedAgain = dataObject(assertSuccess(deleteAgainResp));
        assertEquals("REVOKED", deletedAgain.get("status").getAsString());
        assertEquals(deletedUpdatedAt, deletedAgain.get("updatedAt").getAsLong());

        MockHttpServletResponse detailResp = get("/api/credentials/app-b", ADMIN_TOKEN, null);
        JsonObject detail = dataObject(assertSuccess(detailResp));
        assertEquals("REVOKED", detail.get("status").getAsString());
        assertEquals("DYNAMIC", detail.get("source").getAsString());
        assertEquals(Boolean.FALSE, detail.get("hasSecret").getAsBoolean());

        JsonObject activeList = assertSuccess(get("/api/credentials", ADMIN_TOKEN, null));
        assertEquals(0, activeList.getAsJsonArray("data").size());
        JsonObject allList = assertSuccess(get("/api/credentials?includeRevoked=true", ADMIN_TOKEN, null));
        JsonArray allData = allList.getAsJsonArray("data");
        assertEquals(1, allData.size());
        assertEquals("REVOKED", allData.get(0).getAsJsonObject().get("status").getAsString());

        assertError(call("DELETE", "/api/credentials/never-existed", null, ADMIN_TOKEN, null, null, null),
                404, "credential not found");
        assertError(call("PUT", "/api/credentials/never-existed", null, ADMIN_TOKEN, JSON_UTF8,
                "{\"enabled\":false}", null), 404, "credential not found");
        assertError(call("POST", "/api/credentials/never-existed/rotate", null, ADMIN_TOKEN,
                null, null, null), 404, "credential not found");
    }

    @Test
    public void contentTypeBodyLimitJsonErrorsUnknownPathsAndMethods() throws Exception {
        String validBody = "{\"appId\":\"app-plus\",\"secret\":\"plus-secret-123456\"}";

        assertError(call("POST", "/api/credentials", null, ADMIN_TOKEN, "text/plain", validBody, null),
                415, "unsupported media type");
        assertError(call("POST", "/api/credentials", null, ADMIN_TOKEN,
                "application/json; charset=ISO-8859-1", validBody, null), 415, "unsupported media type");
        assertTrue(store.entries(true).isEmpty());

        assertSuccess(call("POST", "/api/credentials", null, ADMIN_TOKEN,
                "application/vnd.gateway+json; charset=UTF-8", validBody, null));
        assertNotNull(store.get("app-plus"));

        assertError(call("POST", "/api/credentials", null, ADMIN_TOKEN, JSON_UTF8,
                "{not json", null), 400, "malformed JSON request body");
        assertError(call("POST", "/api/credentials", null, ADMIN_TOKEN, JSON_UTF8,
                "[]", null), 400, "request body must be a JSON object");
        assertError(call("POST", "/api/credentials", null, ADMIN_TOKEN, null, null, null),
                400, "request body must not be empty");
        assertError(call("PUT", "/api/credentials/app-plus", null, ADMIN_TOKEN, null, null, null),
                400, "request body must not be empty");
        assertError(call("POST", "/api/credentials/app-plus/rotate", null, ADMIN_TOKEN, JSON_UTF8,
                "{bad", null), 400, "malformed JSON request body");

        settings.setMaxBodyBytes(32L);
        String tooBig = "{\"appId\":\"too-big\",\"secret\":\"0123456789abcdef\"}";
        assertTrue(tooBig.length() > 32);
        MockHttpServletResponse tooBigResp = call("POST", "/api/credentials", null, ADMIN_TOKEN,
                JSON_UTF8, tooBig, null);
        assertError(tooBigResp, 413, "exceeds maximum allowed size");
        assertNull(store.get("too-big"));
        settings.setMaxBodyBytes(1048576L);

        assertError(get("/api/unknown", ADMIN_TOKEN, null), 404, "unknown admin path");
        assertError(call("POST", "/api/unknown", null, ADMIN_TOKEN, JSON_UTF8, "{}", null),
                404, "unknown admin path");
        assertError(call("PUT", "/api/unknown", null, ADMIN_TOKEN, JSON_UTF8, "{}", null),
                404, "unknown admin path");
        assertError(call("DELETE", "/api/unknown", null, ADMIN_TOKEN, null, null, null),
                404, "unknown admin path");

        MockHttpServletResponse methodResp = call("DELETE", "/api/credentials", null, ADMIN_TOKEN,
                null, null, null);
        assertError(methodResp, 405, "method not allowed");
        assertTrue(methodResp.getHeader("Allow").contains("GET"));
        assertTrue(methodResp.getHeader("Allow").contains("POST"));
        MockHttpServletResponse itemPost = call("POST", "/api/credentials/app-plus", null,
                ADMIN_TOKEN, JSON_UTF8, "{}", null);
        assertError(itemPost, 405, "method not allowed");
        assertEquals("GET, PUT, DELETE", itemPost.getHeader("Allow"));
        MockHttpServletResponse rotatePut = call("PUT", "/api/credentials/app-plus/rotate", null,
                ADMIN_TOKEN, JSON_UTF8, "{}", null);
        assertError(rotatePut, 405, "method not allowed");
        assertEquals("POST", rotatePut.getHeader("Allow"));

        assertError(get("/api/credentials/bad%2Fid", ADMIN_TOKEN, null), 400, "invalid appId");
        assertSuccess(call("POST", "/api/credentials", null, ADMIN_TOKEN, JSON_UTF8,
                "{\"appId\":\"app.dot\",\"secret\":\"dot-secret-123456\"}", null));
        JsonObject decoded = dataObject(assertSuccess(get("/api/credentials/app%2Edot", ADMIN_TOKEN, null)));
        assertEquals("app.dot", decoded.get("appId").getAsString());
    }

    @Test
    public void legacyConstructorReturns501ForCredentialRoutesAndOldEndpointsRemainUnchanged()
            throws Exception {
        GatewayAdminServlet legacy = new GatewayAdminServlet(holder, collector, new Runnable() {
            @Override
            public void run() {
                refreshed.set(true);
            }
        });

        String createBody = "{\"appId\":\"legacy-app\",\"secret\":\"legacy-secret-123456\"}";
        assertError(call(legacy, "GET", "/api/credentials", null, ADMIN_TOKEN, null, null, null),
                501, "credential admin not enabled");
        assertError(call(legacy, "GET", "/api/credentials/legacy-app", null, ADMIN_TOKEN,
                null, null, null), 501, "credential admin not enabled");
        assertError(call(legacy, "POST", "/api/credentials", null, ADMIN_TOKEN, JSON_UTF8,
                createBody, null), 501, "credential admin not enabled");
        assertError(call(legacy, "POST", "/api/credentials/legacy-app/rotate", null, ADMIN_TOKEN,
                null, null, null), 501, "credential admin not enabled");
        assertError(call(legacy, "PUT", "/api/credentials/legacy-app", null, ADMIN_TOKEN, JSON_UTF8,
                "{\"enabled\":false}", null), 501, "credential admin not enabled");
        assertError(call(legacy, "DELETE", "/api/credentials/legacy-app", null, ADMIN_TOKEN,
                null, null, null), 501, "credential admin not enabled");
        assertError(call(legacy, "GET", "/api/credentials", null, null, null, null, null),
                401, "invalid admin token");
        assertTrue(store.entries(true).isEmpty());

        JsonObject overview = assertSuccess(get("/api/overview", ADMIN_TOKEN, null));
        assertTrue(dataObject(overview).has("totalRequests"));
        JsonObject metrics = assertSuccess(get("/api/metrics?window=30", ADMIN_TOKEN, null));
        assertTrue(dataObject(metrics).has("series"));
        JsonObject logs = assertSuccess(get("/api/logs?limit=5", ADMIN_TOKEN, null));
        assertTrue(logs.get("data").isJsonArray());
        JsonObject reload = assertSuccess(call("POST", "/api/reload", null, ADMIN_TOKEN,
                null, null, null));
        assertEquals(Boolean.TRUE, dataObject(reload).get("refreshed").getAsBoolean());
        assertTrue(refreshed.get());

        // The four-argument constructor keeps the same legacy endpoint behavior.
        refreshed.set(false);
        assertSuccess(call("POST", "/api/reload", null, ADMIN_TOKEN, null, null, null));
        assertTrue(refreshed.get());
        assertSuccess(get("/api/overview", ADMIN_TOKEN, null));
    }

    private static final class NoopAuditSink implements AdminAuditSink {
        @Override
        public void record(AdminAuditEvent event) {
        }
    }
}
