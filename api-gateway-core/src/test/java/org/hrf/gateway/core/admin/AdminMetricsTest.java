package org.hrf.gateway.core.admin;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.gateway.core.config.AdminSettings;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.core.metrics.InMemoryMetricsCollector;
import org.hrf.gateway.model.AccessRecord;
import org.hrf.gateway.model.MetricsSnapshot;
import org.hrf.gateway.model.RequestOutcome;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AdminMetricsTest {

    private InMemoryMetricsCollector collector;
    private GatewaySettings settings;
    private GatewayAdminServlet servlet;
    private final AtomicBoolean refreshed = new AtomicBoolean(false);

    @Before
    public void setUp() {
        collector = new InMemoryMetricsCollector();
        settings = new GatewaySettings();
        AdminSettings admin = new AdminSettings();
        admin.setEnabled(true);
        admin.setToken("admin-secret");
        settings.setAdmin(admin);
        servlet = new GatewayAdminServlet(new SettingsHolder(settings), collector, new Runnable() {
            @Override
            public void run() {
                refreshed.set(true);
            }
        });
    }

    @After
    public void tearDown() {
        collector.stop();
    }

    private void record(String api, RequestOutcome outcome, long elapsed) {
        collector.requestStarted();
        collector.requestCompleted(new AccessRecord(System.currentTimeMillis(), "req-" + api,
                "app1", api, "127.0.0.1", elapsed, outcome, outcome == RequestOutcome.SUCCESS ? 200 : 429,
                outcome == RequestOutcome.SUCCESS ? null : "error"));
    }

    @Test
    public void collectorAggregatesMetricsAndLogs() {
        record("api.a", RequestOutcome.SUCCESS, 10);
        record("api.a", RequestOutcome.RATE_LIMITED, 100);
        record("api.b", RequestOutcome.SUCCESS, 20);
        collector.flush();

        MetricsSnapshot snapshot = collector.snapshot(60);
        assertEquals(3L, snapshot.getTotalRequests());
        assertTrue(snapshot.getQps() > 0.0);
        assertEquals(2.0 / 3.0, snapshot.getSuccessRate(), 0.001);
        assertEquals(100L, snapshot.getP95Ms());
        assertEquals(100L, snapshot.getP99Ms());
        assertEquals(0, snapshot.getInFlight());
        assertEquals(Long.valueOf(2L), snapshot.getOutcomeCounts().get("SUCCESS"));
        assertEquals(Long.valueOf(1L), snapshot.getOutcomeCounts().get("RATE_LIMITED"));
        assertEquals(60, snapshot.getSeries().size());
        assertTrue(snapshot.getApis().size() >= 2);
        assertEquals("api.a", snapshot.getApis().get(0).getApiName());
        assertEquals(2L, snapshot.getApis().get(0).getCount());

        assertEquals(3, collector.recentLogs(10).size());
        assertEquals("api.b", collector.recentLogs(1).get(0).getApiName());
    }

    @Test
    public void collectorTracksInFlightRequests() {
        collector.requestStarted();
        assertEquals(1, collector.snapshot(60).getInFlight());
        collector.requestCompleted(new AccessRecord(System.currentTimeMillis(), "r", null, "api",
                "127.0.0.1", 5, RequestOutcome.SUCCESS, 200, null));
        assertEquals(0, collector.snapshot(60).getInFlight());
    }

    @Test
    public void adminRequiresTokenAndServesOverviewMetricsLogsAndPage() throws Exception {
        record("api.a", RequestOutcome.SUCCESS, 12);
        collector.flush();

        MockHttpServletResponse noToken = get("/api/overview", null, "127.0.0.1");
        assertEquals(401, noToken.getStatus());

        MockHttpServletResponse wrongToken = get("/api/overview", "wrong", "127.0.0.1");
        assertEquals(401, wrongToken.getStatus());

        MockHttpServletResponse overview = get("/api/overview", "admin-secret", "127.0.0.1");
        assertEquals(200, overview.getStatus());
        JsonObject overviewJson = new JsonParser().parse(overview.getContentAsString()).getAsJsonObject();
        assertEquals("200", overviewJson.get("code").getAsString());
        JsonObject data = overviewJson.get("data").getAsJsonObject();
        assertEquals(1L, data.get("totalRequests").getAsLong());

        MockHttpServletResponse metricsResp = get("/api/metrics?window=30", "admin-secret", "127.0.0.1");
        assertEquals(200, metricsResp.getStatus());
        assertTrue(metricsResp.getContentAsString().contains("\"series\""));

        MockHttpServletResponse logs = get("/api/logs?limit=5", "admin-secret", "127.0.0.1");
        assertEquals(200, logs.getStatus());
        JsonObject logsJson = new JsonParser().parse(logs.getContentAsString()).getAsJsonObject();
        JsonArray logsData = logsJson.get("data").getAsJsonArray();
        assertEquals(1, logsData.size());
        assertEquals("api.a", logsData.get(0).getAsJsonObject().get("apiName").getAsString());

        MockHttpServletResponse page = get("/", null, "127.0.0.1");
        assertEquals(200, page.getStatus());
        assertTrue(page.getContentType().contains("text/html"));
        assertTrue(page.getContentAsString().contains("API Gateway Monitor"));
        assertFalse(page.getContentAsString().contains("https://cdn"));
    }

    @Test
    public void adminIpAllowlistSupported() throws Exception {
        settings.getAdmin().setIpAllowlist(new LinkedHashSet<String>(Arrays.asList("10.0.0.0/8")));
        MockHttpServletResponse blocked = get("/api/overview", "admin-secret", "127.0.0.1");
        assertEquals(403, blocked.getStatus());
        MockHttpServletResponse allowed = get("/api/overview", "admin-secret", "10.1.2.3");
        assertEquals(200, allowed.getStatus());
    }

    @Test
    public void adminReloadInvokesActionAndDisabledReturns404() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setMethod("POST");
        req.setPathInfo("/api/reload");
        req.addHeader("X-Admin-Token", "admin-secret");
        MockHttpServletResponse resp = new MockHttpServletResponse();
        servlet.service(req, resp);
        assertEquals(200, resp.getStatus());
        assertTrue(refreshed.get());

        settings.getAdmin().setEnabled(false);
        MockHttpServletResponse disabled = get("/api/overview", "admin-secret", "127.0.0.1");
        assertEquals(404, disabled.getStatus());
    }

    private MockHttpServletResponse get(String pathWithQuery, String token, String remoteIp) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setMethod("GET");
        String path = pathWithQuery;
        String query = null;
        int q = pathWithQuery.indexOf('?');
        if (q >= 0) {
            path = pathWithQuery.substring(0, q);
            query = pathWithQuery.substring(q + 1);
        }
        req.setPathInfo(path);
        if (query != null) {
            req.setQueryString(query);
            for (String pair : query.split("&")) {
                String[] kv = pair.split("=", 2);
                req.setParameter(kv[0], kv.length > 1 ? kv[1] : "");
            }
        }
        if (token != null) {
            req.addHeader("X-Admin-Token", token);
        }
        req.setRemoteAddr(remoteIp);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        servlet.service(req, resp);
        return resp;
    }
}
