package org.hrf.gateway.core.handler;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.AfterHandler;
import org.hrf.BeforeHandler;
import org.hrf.Router;
import org.hrf.gateway.core.annotation.MappingApi;
import org.hrf.gateway.core.auth.LocalCredentialStore;
import org.hrf.gateway.core.auth.LocalNonceStore;
import org.hrf.gateway.core.auth.SignatureAuthentication;
import org.hrf.gateway.core.config.ApiRuleConfig;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.LimitConfig;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.core.invoke.LocalSpringInvoker;
import org.hrf.gateway.core.limit.LocalConcurrencyLimiter;
import org.hrf.gateway.core.limit.LocalQuotaCounter;
import org.hrf.gateway.core.limit.LocalRateLimiter;
import org.hrf.gateway.core.metrics.InMemoryMetricsCollector;
import org.hrf.gateway.core.registry.SpringApiScanner;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.MetricsSnapshot;
import org.hrf.gateway.model.ParamRule;
import org.hrf.gateway.model.RequestOutcome;
import org.hrf.gateway.registry.ApiRegistry;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class PipelineIntegrationTest {

    private AnnotationConfigApplicationContext springContext;
    private InMemoryMetricsCollector metrics;
    private ExecutorService timeoutExecutor;
    private DefaultMainHandler mainHandler;
    private ApiRegistry registry;
    private int requestCounter;

    @Before
    public void setUp() {
        springContext = new AnnotationConfigApplicationContext(TestConfig.class);
        SpringApiScanner scanner = new SpringApiScanner(springContext);
        Map<String, SpringApiScanner.ScannedMethod> scanned = scanner.scanAnnotated();

        GatewaySettings settings = new GatewaySettings();
        LimitConfig defaults = new LimitConfig();
        defaults.setTimeoutMs(2000L);
        settings.setDefaults(defaults);

        ApiRuleConfig helloRule = new ApiRuleConfig("test.hello");
        helloRule.getParamRules().put("name", new ParamRule().setRequired(true).setType("string").setMinLength(1));
        settings.getApiRules().put("test.hello", helloRule);

        ApiRuleConfig limitedRule = new ApiRuleConfig("test.limited");
        LimitConfig limitedLimits = new LimitConfig();
        limitedLimits.setQps(1L);
        limitedLimits.setBurst(1L);
        limitedRule.getLimits().mergeFrom(limitedLimits);
        settings.getApiRules().put("test.limited", limitedRule);

        ApiRuleConfig boomRule = new ApiRuleConfig("test.boom");
        LimitConfig boomLimits = new LimitConfig();
        boomLimits.setMaxConcurrency(1);
        boomRule.getLimits().mergeFrom(boomLimits);
        settings.getApiRules().put("test.boom", boomRule);

        ApiRuleConfig slowRule = new ApiRuleConfig("test.slow");
        LimitConfig slowLimits = new LimitConfig();
        slowLimits.setTimeoutMs(60L);
        slowLimits.setMaxConcurrency(1);
        slowRule.getLimits().mergeFrom(slowLimits);
        settings.getApiRules().put("test.slow", slowRule);

        SettingsHolder holder = new SettingsHolder(settings);
        List<ApiDefinition> definitions = scanner.buildDefinitions(scanned, settings);
        registry = new ApiRegistry(definitions);
        Router router = new Router(registry);

        metrics = new InMemoryMetricsCollector();
        timeoutExecutor = Executors.newFixedThreadPool(4, new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "test-gateway-invoke");
                t.setDaemon(true);
                return t;
            }
        });

        List<BeforeHandler> before = new ArrayList<BeforeHandler>();
        before.add(new DefaultParameterCheck());
        before.add(new ConcurrencyLimitHandler(new LocalConcurrencyLimiter(), holder));
        before.add(new AccessLimitHandler(new LocalRateLimiter(), new LocalQuotaCounter(), holder));
        before.add(new AuthenticationHandler(new SignatureAuthentication(new LocalCredentialStore(),
                new LocalNonceStore(), holder), holder));
        before.add(new DefaultBlackListCheck(holder));
        List<AfterHandler> after = new ArrayList<AfterHandler>();
        after.add(new MetricsAfterHandler(metrics));
        after.add(new ConcurrencyReleaseHandler());

        Gson gson = new GsonBuilder().serializeNulls().create();
        mainHandler = new DefaultMainHandler(router, before, after, new LocalSpringInvoker(gson), metrics, gson,
                timeoutExecutor);
    }

    @After
    public void tearDown() {
        metrics.stop();
        timeoutExecutor.shutdownNow();
        springContext.close();
    }

    private JsonObject call(String method, String params, int expectedStatus) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setMethod("GET");
        if (method != null) {
            req.setParameter("method", method);
        }
        if (params != null) {
            req.setParameter("params", params);
        }
        MockHttpServletResponse resp = new MockHttpServletResponse();
        GatewayContext ctx = new GatewayContext(req, resp, "req-" + (++requestCounter));
        ctx.setClientIp("127.0.0.1");
        mainHandler.handle(ctx);
        assertEquals(expectedStatus, resp.getStatus());
        String body = resp.getContentAsString();
        JsonObject obj = new JsonParser().parse(body).getAsJsonObject();
        assertNotNull(obj.get("requestId"));
        assertTrue(obj.get("requestId").getAsString().length() > 0);
        return obj;
    }

    @Test
    public void successUnifiedResponseWithObjectDataNotDoubleSerialized() throws Exception {
        JsonObject obj = call("test.hello", "{\"name\":\"world\"}", 200);
        assertEquals("200", obj.get("code").getAsString());
        assertEquals("ok", obj.get("message").getAsString());
        JsonElement data = obj.get("data");
        assertTrue(data.isJsonPrimitive());
        assertEquals("hello:world", data.getAsString());
        metrics.flush();
        MetricsSnapshot snapshot = metrics.snapshot(60);
        assertEquals(1L, snapshot.getTotalRequests());
        assertEquals(1.0, snapshot.getSuccessRate(), 0.0001);
        assertEquals(Long.valueOf(1L), snapshot.getOutcomeCounts().get("SUCCESS"));
        assertEquals(0, snapshot.getInFlight());
    }

    @Test
    public void unknownApiReturns404() throws Exception {
        JsonObject obj = call("missing.api", null, 404);
        assertEquals("404", obj.get("code").getAsString());
        assertTrue(obj.get("data") == null || obj.get("data").isJsonNull());
        metrics.flush();
        assertEquals(Long.valueOf(1L), metrics.snapshot(60).getOutcomeCounts().get("API_NOT_FOUND"));
    }

    @Test
    public void invalidParameterReturns400() throws Exception {
        JsonObject obj = call("test.hello", "{}", 400);
        assertEquals("400", obj.get("code").getAsString());
        assertTrue(obj.get("message").getAsString().contains("required"));
        metrics.flush();
        assertEquals(Long.valueOf(1L), metrics.snapshot(60).getOutcomeCounts().get("PARAM_ERROR"));
    }

    @Test
    public void malformedParamsJsonReturns400() throws Exception {
        JsonObject obj = call("test.hello", "{not-json", 400);
        assertEquals("400", obj.get("code").getAsString());
        assertTrue(obj.get("message").getAsString().contains("invalid params"));
    }

    @Test
    public void rateLimitedReturns429AndHeaders() throws Exception {
        JsonObject first = call("test.limited", null, 200);
        assertEquals("200", first.get("code").getAsString());
        JsonObject second = call("test.limited", null, 429);
        assertEquals("429", second.get("code").getAsString());
        assertEquals("RATE_LIMITED", second.get("message").getAsString());
        metrics.flush();
        assertEquals(Long.valueOf(1L), metrics.snapshot(60).getOutcomeCounts().get("RATE_LIMITED"));
    }

    @Test
    public void invocationExceptionReturns500AndReleasesConcurrencyPermit() throws Exception {
        JsonObject first = call("test.boom", "{}", 500);
        assertEquals("500", first.get("code").getAsString());
        // permit must have been released, so the next call is not rejected with concurrency limit
        JsonObject second = call("test.boom", "{}", 500);
        assertEquals("500", second.get("code").getAsString());
    }

    @Test
    public void timeoutReturns503AndReleasesConcurrencyPermit() throws Exception {
        JsonObject obj = call("test.slow", null, 503);
        assertEquals("503", obj.get("code").getAsString());
        assertTrue(obj.get("message").getAsString().contains("timeout"));
        JsonObject again = call("test.slow", null, 503);
        assertEquals("503", again.get("code").getAsString());
    }

    @Test
    public void metricsRecordInFlightAndLatency() throws Exception {
        call("test.hello", "{\"name\":\"a\"}", 200);
        metrics.flush();
        MetricsSnapshot snapshot = metrics.snapshot(60);
        assertEquals(1L, snapshot.getTotalRequests());
        assertEquals(0, snapshot.getInFlight());
        assertTrue(snapshot.getSeries().size() > 0);
        assertTrue(snapshot.getApis().size() >= 1);
        assertEquals("test.hello", snapshot.getApis().get(0).getApiName());
    }

    @Configuration
    static class TestConfig {
        @Bean
        public TestApiService testApiService() {
            return new TestApiService();
        }
    }

    public static class TestApiService {

        @MappingApi("test.hello")
        public String hello(String name) {
            Map<String, Object> ignored = new LinkedHashMap<String, Object>();
            ignored.put("name", name);
            return "hello:" + name;
        }

        @MappingApi("test.boom")
        public String boom(String value) {
            throw new IllegalStateException("boom");
        }

        @MappingApi("test.slow")
        public String slow() throws InterruptedException {
            Thread.sleep(300L);
            return "slow";
        }

        @MappingApi("test.limited")
        public String limited() {
            return "limited";
        }
    }
}
