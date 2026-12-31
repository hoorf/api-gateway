package org.hrf.gateway.core.admin;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.gateway.core.auth.CredentialStateStore;
import org.hrf.gateway.core.auth.DynamicCredentialStore;
import org.hrf.gateway.core.auth.DynamicRecord;
import org.hrf.gateway.core.config.AdminSettings;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.core.metrics.InMemoryMetricsCollector;
import org.hrf.gateway.spi.AppCredential;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class CredentialAdminAuditTest {

    private static final String ADMIN_TOKEN = "ADMIN-TOKEN-SECRET-999";

    @Test
    public void successfulMutationsEmitCorrectAuditEventsWithoutSecrets() {
        DynamicCredentialStore store = new DynamicCredentialStore();
        CapturingSink sink = new CapturingSink();
        CredentialAdminService service = new CredentialAdminService(store, sink, 16);
        String createSecret = "audit-secret-123456789";
        String rotateSecret = "rotated-audit-secret-12345";

        service.create(json("{\"appId\":\"audit-app\",\"secret\":\"" + createSecret + "\","
                + "\"enabled\":true,\"allowedApis\":[\"api.one\",\"api.two\"],\"expiresAt\":0}"),
                "10.0.0.7");
        assertEquals(1, sink.events.size());
        AdminAuditEvent created = sink.events.get(0);
        assertEquals("CREATE", created.getAction());
        assertEquals("audit-app", created.getAppId());
        assertEquals("10.0.0.7", created.getRemoteIp());
        assertEquals("SUCCESS", created.getResult());
        assertNull(created.getError());
        assertTrue(created.getTimestamp() > 0L);
        assertTrue(created.getChangedFields().contains("appId"));
        assertTrue(created.getChangedFields().contains("secret"));
        assertTrue(created.getChangedFields().contains("enabled"));
        assertTrue(created.getChangedFields().contains("allowedApis"));
        assertTrue(created.getChangedFields().contains("expiresAt"));
        assertTrue(created.isEnabled());
        assertEquals(2, created.getAllowedApiCount());
        assertEquals(0L, created.getExpiresAt());
        assertEquals("DYNAMIC", created.getSource());

        service.update("audit-app", json("{\"enabled\":false,\"allowedApis\":[\"api.three\"]}"),
                "10.0.0.8");
        assertEquals(2, sink.events.size());
        AdminAuditEvent updated = sink.events.get(1);
        assertEquals("UPDATE", updated.getAction());
        assertEquals("audit-app", updated.getAppId());
        assertEquals("10.0.0.8", updated.getRemoteIp());
        assertEquals("SUCCESS", updated.getResult());
        assertNull(updated.getError());
        assertEquals("enabled,allowedApis", updated.getChangedFields());
        assertFalse(updated.isEnabled());
        assertEquals(1, updated.getAllowedApiCount());
        assertEquals("DYNAMIC", updated.getSource());

        service.rotate("audit-app", json("{\"secret\":\"" + rotateSecret + "\"}"), "10.0.0.9");
        assertEquals(3, sink.events.size());
        AdminAuditEvent rotated = sink.events.get(2);
        assertEquals("ROTATE", rotated.getAction());
        assertEquals("audit-app", rotated.getAppId());
        assertEquals("10.0.0.9", rotated.getRemoteIp());
        assertEquals("SUCCESS", rotated.getResult());
        assertNull(rotated.getError());
        assertEquals("secret", rotated.getChangedFields());
        assertEquals("DYNAMIC", rotated.getSource());

        service.revoke("audit-app", "10.0.0.10");
        assertEquals(4, sink.events.size());
        AdminAuditEvent revoked = sink.events.get(3);
        assertEquals("REVOKE", revoked.getAction());
        assertEquals("audit-app", revoked.getAppId());
        assertEquals("10.0.0.10", revoked.getRemoteIp());
        assertEquals("SUCCESS", revoked.getResult());
        assertNull(revoked.getError());
        assertEquals("revoked", revoked.getChangedFields());
        assertFalse(revoked.isEnabled());
        assertEquals(0, revoked.getAllowedApiCount());
        assertEquals("DYNAMIC", revoked.getSource());

        assertNoLeak(sink.events, createSecret, rotateSecret, ADMIN_TOKEN);
    }

    @Test
    public void failedMutationsEmitFailureAuditEventsWithoutSecrets() {
        DynamicCredentialStore store = new DynamicCredentialStore();
        CapturingSink sink = new CapturingSink();
        CredentialAdminService service = new CredentialAdminService(store, sink, 16);

        expectError(400, () -> service.create(json(
                "{\"appId\":\"bad-app\",\"secret\":\"tiny-secret\"}"), "10.0.0.1"));
        AdminAuditEvent invalid = sink.events.get(sink.events.size() - 1);
        assertEquals("CREATE", invalid.getAction());
        assertEquals("bad-app", invalid.getAppId());
        assertEquals("10.0.0.1", invalid.getRemoteIp());
        assertEquals("FAILURE", invalid.getResult());
        assertNotNull(invalid.getError());
        assertTrue(invalid.getError().contains("too short"));

        service.create(json("{\"appId\":\"dup-app\",\"secret\":\"dup-secret-123456\"}"), "10.0.0.2");
        expectError(409, () -> service.create(json(
                "{\"appId\":\"dup-app\",\"secret\":\"other-secret-123456\"}"), "10.0.0.3"));
        AdminAuditEvent duplicate = sink.events.get(sink.events.size() - 1);
        assertEquals("CREATE", duplicate.getAction());
        assertEquals("dup-app", duplicate.getAppId());
        assertEquals("10.0.0.3", duplicate.getRemoteIp());
        assertEquals("FAILURE", duplicate.getResult());
        assertTrue(duplicate.getError().contains("already exists"));

        expectError(404, () -> service.update("missing-app", json("{\"enabled\":false}"), "10.0.0.4"));
        AdminAuditEvent updateFail = sink.events.get(sink.events.size() - 1);
        assertEquals("UPDATE", updateFail.getAction());
        assertEquals("missing-app", updateFail.getAppId());
        assertEquals("10.0.0.4", updateFail.getRemoteIp());
        assertEquals("FAILURE", updateFail.getResult());
        assertTrue(updateFail.getError().contains("credential not found"));

        expectError(404, () -> service.rotate("missing-app", null, "10.0.0.5"));
        AdminAuditEvent rotateFail = sink.events.get(sink.events.size() - 1);
        assertEquals("ROTATE", rotateFail.getAction());
        assertEquals("missing-app", rotateFail.getAppId());
        assertEquals("10.0.0.5", rotateFail.getRemoteIp());
        assertEquals("FAILURE", rotateFail.getResult());
        assertTrue(rotateFail.getError().contains("credential not found"));

        expectError(404, () -> service.revoke("missing-app", "10.0.0.6"));
        AdminAuditEvent revokeFail = sink.events.get(sink.events.size() - 1);
        assertEquals("REVOKE", revokeFail.getAction());
        assertEquals("missing-app", revokeFail.getAppId());
        assertEquals("10.0.0.6", revokeFail.getRemoteIp());
        assertEquals("FAILURE", revokeFail.getResult());
        assertTrue(revokeFail.getError().contains("credential not found"));

        String persistSecret = "persist-secret-123456789";
        DynamicCredentialStore failingStore = new DynamicCredentialStore(
                Collections.<String, AppCredential>emptyMap(), new FailingStateStore());
        CapturingSink persistSink = new CapturingSink();
        CredentialAdminService persistService = new CredentialAdminService(failingStore, persistSink, 16);
        expectError(500, () -> persistService.create(json(
                "{\"appId\":\"persist-app\",\"secret\":\"" + persistSecret + "\"}"), "10.0.0.11"));
        AdminAuditEvent persistFail = persistSink.events.get(0);
        assertEquals("CREATE", persistFail.getAction());
        assertEquals("persist-app", persistFail.getAppId());
        assertEquals("10.0.0.11", persistFail.getRemoteIp());
        assertEquals("FAILURE", persistFail.getResult());
        assertEquals("STATE_PERSIST_FAILED", persistFail.getError());

        assertNoLeak(sink.events, ADMIN_TOKEN, "tiny-secret", "other-secret-123456");
        assertNoLeak(persistSink.events, persistSecret, ADMIN_TOKEN);
        assertNull(failingStore.get("persist-app"));
    }

    @Test
    public void servletRejectedRequestsEmitFailureAuditEvents() throws Exception {
        DynamicCredentialStore store = new DynamicCredentialStore();
        CapturingSink sink = new CapturingSink();
        CredentialAdminService service = new CredentialAdminService(store, sink, 16);
        GatewaySettings settings = new GatewaySettings();
        AdminSettings admin = new AdminSettings();
        admin.setEnabled(true);
        admin.setToken(ADMIN_TOKEN);
        settings.setAdmin(admin);
        InMemoryMetricsCollector collector = new InMemoryMetricsCollector();
        try {
            GatewayAdminServlet servlet = new GatewayAdminServlet(new SettingsHolder(settings), collector,
                    new Runnable() {
                        @Override
                        public void run() {
                        }
                    }, service);

            MockHttpServletResponse unauthorized = call(servlet, "POST", "/api/credentials", null,
                    JSON, "{\"appId\":\"x\"}", "192.168.1.50");
            assertEquals(401, unauthorized.getStatus());
            assertTrue("auth failures must not emit mutation audit events", sink.events.isEmpty());

            MockHttpServletResponse malformed = call(servlet, "POST", "/api/credentials", ADMIN_TOKEN,
                    JSON, "{not-json", "192.168.1.50");
            assertEquals(400, malformed.getStatus());
            AdminAuditEvent createRejected = sink.events.get(sink.events.size() - 1);
            assertEquals("CREATE", createRejected.getAction());
            assertEquals("192.168.1.50", createRejected.getRemoteIp());
            assertEquals("FAILURE", createRejected.getResult());
            assertTrue(createRejected.getError().contains("malformed JSON"));

            MockHttpServletResponse wrongType = call(servlet, "POST", "/api/credentials", ADMIN_TOKEN,
                    "text/plain", "{\"appId\":\"x\",\"secret\":\"plain-secret-123456\"}", "192.168.1.51");
            assertEquals(415, wrongType.getStatus());
            AdminAuditEvent contentTypeRejected = sink.events.get(sink.events.size() - 1);
            assertEquals("CREATE", contentTypeRejected.getAction());
            assertEquals("192.168.1.51", contentTypeRejected.getRemoteIp());
            assertEquals("FAILURE", contentTypeRejected.getResult());
            assertTrue(contentTypeRejected.getError().contains("unsupported media type"));

            MockHttpServletResponse emptyUpdate = call(servlet, "PUT", "/api/credentials/app-x",
                    ADMIN_TOKEN, null, null, "192.168.1.52");
            assertEquals(400, emptyUpdate.getStatus());
            AdminAuditEvent updateRejected = sink.events.get(sink.events.size() - 1);
            assertEquals("UPDATE", updateRejected.getAction());
            assertEquals("app-x", updateRejected.getAppId());
            assertEquals("192.168.1.52", updateRejected.getRemoteIp());
            assertEquals("FAILURE", updateRejected.getResult());
            assertTrue(updateRejected.getError().contains("request body must not be empty"));

            MockHttpServletResponse badRotate = call(servlet, "POST", "/api/credentials/app-x/rotate",
                    ADMIN_TOKEN, JSON, "{bad", "192.168.1.53");
            assertEquals(400, badRotate.getStatus());
            AdminAuditEvent rotateRejected = sink.events.get(sink.events.size() - 1);
            assertEquals("ROTATE", rotateRejected.getAction());
            assertEquals("app-x", rotateRejected.getAppId());
            assertEquals("FAILURE", rotateRejected.getResult());

            MockHttpServletResponse badDelete = call(servlet, "DELETE", "/api/credentials/bad%2Fid",
                    ADMIN_TOKEN, null, null, "192.168.1.54");
            assertEquals(400, badDelete.getStatus());
            AdminAuditEvent deleteRejected = sink.events.get(sink.events.size() - 1);
            assertEquals("REVOKE", deleteRejected.getAction());
            assertEquals("bad/id", deleteRejected.getAppId());
            assertEquals("FAILURE", deleteRejected.getResult());
            assertTrue(deleteRejected.getError().contains("invalid appId"));

            int eventsBeforeGet = sink.events.size();
            MockHttpServletResponse list = call(servlet, "GET", "/api/credentials", ADMIN_TOKEN,
                    null, null, "192.168.1.55");
            assertEquals(200, list.getStatus());
            assertEquals("queries must not emit mutation audit events", eventsBeforeGet, sink.events.size());

            assertNoLeak(sink.events, ADMIN_TOKEN, "plain-secret-123456");
        } finally {
            collector.stop();
        }
    }

    @Test
    public void defaultJulAuditSinkLogsWithoutSecretsOrAdminToken() throws Exception {
        Logger auditLogger = Logger.getLogger("org.hrf.gateway.core.admin.audit");
        Logger servletLogger = Logger.getLogger(GatewayAdminServlet.class.getName());
        CapturingLogHandler auditHandler = new CapturingLogHandler();
        CapturingLogHandler servletHandler = new CapturingLogHandler();
        Level oldAuditLevel = auditLogger.getLevel();
        boolean oldAuditParent = auditLogger.getUseParentHandlers();
        Level oldServletLevel = servletLogger.getLevel();
        boolean oldServletParent = servletLogger.getUseParentHandlers();
        auditLogger.setLevel(Level.ALL);
        auditLogger.setUseParentHandlers(false);
        auditLogger.addHandler(auditHandler);
        servletLogger.setLevel(Level.ALL);
        servletLogger.setUseParentHandlers(false);
        servletLogger.addHandler(servletHandler);
        try {
            String firstSecret = "LOG-SECRET-ONE-123456";
            String secondSecret = "LOG-SECRET-TWO-123456";
            String thirdSecret = "LOG-SECRET-THREE-12345";
            DynamicCredentialStore store = new DynamicCredentialStore();
            CredentialAdminService service = new CredentialAdminService(store,
                    new JulAdminAuditSink(), 16);
            service.create(json("{\"appId\":\"log-app\",\"secret\":\"" + firstSecret + "\"}"),
                    "10.1.1.1");
            service.update("log-app", json("{\"enabled\":false}"), "10.1.1.2");
            service.rotate("log-app", json("{\"secret\":\"" + secondSecret + "\"}"), "10.1.1.3");
            service.revoke("log-app", "10.1.1.4");
            assertEquals(4, auditHandler.messages.size());
            String combined = auditHandler.join();
            assertTrue(combined.contains("action=CREATE"));
            assertTrue(combined.contains("action=UPDATE"));
            assertTrue(combined.contains("action=ROTATE"));
            assertTrue(combined.contains("action=REVOKE"));
            assertFalse(combined.contains(firstSecret));
            assertFalse(combined.contains(secondSecret));
            assertFalse(combined.contains(thirdSecret));
            assertFalse(combined.contains(ADMIN_TOKEN));

            auditHandler.messages.clear();
            GatewaySettings settings = new GatewaySettings();
            AdminSettings admin = new AdminSettings();
            admin.setEnabled(true);
            admin.setToken(ADMIN_TOKEN);
            settings.setAdmin(admin);
            InMemoryMetricsCollector collector = new InMemoryMetricsCollector();
            try {
                GatewayAdminServlet servlet = new GatewayAdminServlet(new SettingsHolder(settings), collector,
                        new Runnable() {
                            @Override
                            public void run() {
                            }
                        }, service);
                String servletSecret = "PLAINTEXT-SERVLET-SECRET-123456";
                assertEquals(200, call(servlet, "POST", "/api/credentials", ADMIN_TOKEN, JSON,
                        "{\"appId\":\"servlet-log-app\",\"secret\":\"" + servletSecret + "\"}",
                        "10.1.1.5").getStatus());
                assertEquals(200, call(servlet, "POST", "/api/credentials/servlet-log-app/rotate",
                        ADMIN_TOKEN, JSON, "{\"secret\":\"PLAINTEXT-ROTATED-123456\"}",
                        "10.1.1.6").getStatus());
                assertEquals(200, call(servlet, "GET", "/api/credentials", ADMIN_TOKEN, null, null,
                        "10.1.1.6").getStatus());
                assertEquals(400, call(servlet, "POST", "/api/credentials", ADMIN_TOKEN, JSON,
                        "{bad", "10.1.1.7").getStatus());

                String allLogs = auditHandler.join() + "\n" + servletHandler.join();
                assertFalse(allLogs.contains(ADMIN_TOKEN));
                assertFalse(allLogs.contains(servletSecret));
                assertFalse(allLogs.contains("PLAINTEXT-ROTATED-123456"));
                assertTrue(auditHandler.join().contains("action=CREATE"));
            } finally {
                collector.stop();
            }
        } finally {
            auditLogger.removeHandler(auditHandler);
            auditLogger.setUseParentHandlers(oldAuditParent);
            auditLogger.setLevel(oldAuditLevel);
            servletLogger.removeHandler(servletHandler);
            servletLogger.setUseParentHandlers(oldServletParent);
            servletLogger.setLevel(oldServletLevel);
        }
    }

    @Test
    public void throwingAuditSinkDoesNotBreakMutations() {
        DynamicCredentialStore store = new DynamicCredentialStore();
        CredentialAdminService service = new CredentialAdminService(store, new AdminAuditSink() {
            @Override
            public void record(AdminAuditEvent event) {
                throw new IllegalStateException("audit sink failure");
            }
        }, 16);

        Map<String, Object> created = service.create(json(
                "{\"appId\":\"sink-fail-app\",\"secret\":\"sink-fail-secret-123456\"}"), "10.2.2.2");
        assertEquals("sink-fail-secret-123456", created.get("secret"));
        assertNotNull(store.get("sink-fail-app"));

        CredentialView revoked = service.revoke("sink-fail-app", "10.2.2.3");
        assertEquals("REVOKED", revoked.getStatus());
        assertNull(store.get("sink-fail-app"));
    }

    private static void assertNoLeak(List<AdminAuditEvent> events, String... forbiddenValues) {
        for (AdminAuditEvent event : events) {
            for (String text : eventStrings(event)) {
                if (text == null) {
                    continue;
                }
                for (String forbidden : forbiddenValues) {
                    assertFalse("audit event leaked forbidden value '" + forbidden + "': " + text,
                            text.contains(forbidden));
                }
            }
        }
    }

    private static List<String> eventStrings(AdminAuditEvent event) {
        return Arrays.asList(event.getAction(), event.getAppId(), event.getRemoteIp(),
                event.getResult(), event.getError(), event.getChangedFields(), event.getSource());
    }

    private static JsonObject json(String raw) {
        return new JsonParser().parse(raw).getAsJsonObject();
    }

    private static void expectError(int status, Runnable action) {
        try {
            action.run();
            fail("expected AdminApiException with status " + status);
        } catch (AdminApiException e) {
            assertEquals(status, e.getHttpStatus());
        }
    }

    private static MockHttpServletResponse call(GatewayAdminServlet servlet, String method, String path,
                                                String token, String contentType, String body,
                                                String remoteIp) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setMethod(method);
        req.setPathInfo(path);
        req.setRemoteAddr(remoteIp);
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
        servlet.service(req, resp);
        return resp;
    }

    private static final String JSON = "application/json; charset=UTF-8";

    private static final class CapturingSink implements AdminAuditSink {
        private final List<AdminAuditEvent> events = new ArrayList<AdminAuditEvent>();

        @Override
        public void record(AdminAuditEvent event) {
            events.add(event);
        }
    }

    private static final class CapturingLogHandler extends Handler {
        private final List<String> messages = new ArrayList<String>();

        private CapturingLogHandler() {
            setFormatter(new Formatter() {
                @Override
                public String format(LogRecord record) {
                    return record.getMessage();
                }
            });
        }

        @Override
        public void publish(LogRecord record) {
            if (record != null) {
                messages.add(getFormatter().format(record));
            }
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }

        private String join() {
            StringBuilder sb = new StringBuilder();
            for (String message : messages) {
                sb.append(message).append('\n');
            }
            return sb.toString();
        }
    }

    private static final class FailingStateStore implements CredentialStateStore {
        @Override
        public Map<String, DynamicRecord> load() {
            return new java.util.LinkedHashMap<String, DynamicRecord>();
        }

        @Override
        public void save(Map<String, DynamicRecord> records) {
            throw new IllegalStateException("simulated disk failure");
        }
    }
}
