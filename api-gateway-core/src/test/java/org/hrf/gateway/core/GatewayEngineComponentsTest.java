package org.hrf.gateway.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.Authentication;
import org.hrf.gateway.core.annotation.MappingApi;
import org.hrf.gateway.core.auth.HmacSignatureUtil;
import org.hrf.gateway.core.config.GatewayProperties;
import org.hrf.gateway.core.metrics.InMemoryMetricsCollector;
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
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class GatewayEngineComponentsTest {

    private AnnotationConfigApplicationContext springContext;
    private final List<GatewayEngine> engines = new ArrayList<GatewayEngine>();

    @Before
    public void setUp() {
        springContext = new AnnotationConfigApplicationContext(TestApiConfig.class);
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

    private GatewayEngine createEngineWithAuth(MockEnvironment environment, GatewayComponents components) {
        GatewayProperties props = new GatewayProperties();
        props.getAuth().setEnabled(true);
        return createEngine(environment, props, components);
    }

    private static MockHttpServletRequest jsonPost(String body) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod("POST");
        request.setRequestURI("/api");
        request.setContentType("application/json; charset=UTF-8");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private static MockHttpServletRequest signedGet(String api, String paramsJson, String appId, String secret,
                                                    String nonce) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod("GET");
        request.setRequestURI("/api");
        request.addParameter("method", api);
        if (paramsJson != null) {
            request.addParameter("params", paramsJson);
        }
        String timestamp = String.valueOf(System.currentTimeMillis() / 1000L);
        String signature = HmacSignatureUtil.sign(secret, appId, timestamp, nonce, api, paramsJson);
        request.addHeader(HmacSignatureUtil.HEADER_APP_ID, appId);
        request.addHeader(HmacSignatureUtil.HEADER_TIMESTAMP, timestamp);
        request.addHeader(HmacSignatureUtil.HEADER_NONCE, nonce);
        request.addHeader(HmacSignatureUtil.HEADER_SIGNATURE, signature);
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

    private static Object field(Object target, String name) throws Exception {
        Field declared = target.getClass().getDeclaredField(name);
        declared.setAccessible(true);
        return declared.get(target);
    }

    @Test
    public void builderExposesConfiguredComponentsAndEmptyHasAllNulls() {
        StubComponents stubs = new StubComponents();
        GatewayComponents components = stubs.build();
        assertSame(stubs.invoker, components.getInvoker());
        assertSame(stubs.authentication, components.getAuthentication());
        assertSame(stubs.credentialStore, components.getCredentialStore());
        assertSame(stubs.metricsCollector, components.getMetricsCollector());
        assertSame(stubs.nonceStore, components.getNonceStore());
        assertSame(stubs.rateLimiter, components.getRateLimiter());
        assertSame(stubs.quotaCounter, components.getQuotaCounter());
        assertSame(stubs.concurrencyLimiter, components.getConcurrencyLimiter());

        GatewayComponents empty = GatewayComponents.empty();
        assertNull(empty.getInvoker());
        assertNull(empty.getAuthentication());
        assertNull(empty.getCredentialStore());
        assertNull(empty.getMetricsCollector());
        assertNull(empty.getNonceStore());
        assertNull(empty.getRateLimiter());
        assertNull(empty.getQuotaCounter());
        assertNull(empty.getConcurrencyLimiter());
    }

    @Test
    public void customInvokerAuthenticationMetricsAndCredentialStoreAreInjected() throws Exception {
        RecordingInvoker invoker = new RecordingInvoker();
        RecordingAuthentication authentication = new RecordingAuthentication();
        RecordingCredentialStore credentialStore = new RecordingCredentialStore("app1", "store-secret-123456");
        TrackingMetricsCollector metrics = new TrackingMetricsCollector();
        GatewayComponents components = GatewayComponents.builder()
                .invoker(invoker)
                .authentication(authentication)
                .credentialStore(credentialStore)
                .metricsCollector(metrics)
                .build();
        GatewayEngine engine = createEngineWithAuth(new MockEnvironment(), components);

        CallResult result = call(engine, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"injected\"}}"));

        assertEquals(200, result.status());
        assertEquals("custom-invoker", result.dataString());
        assertEquals(1, authentication.calls.get());
        assertEquals(1, invoker.calls.get());
        assertEquals("component.echo", invoker.lastDefinition.getApiName());
        assertEquals(1, metrics.started.get());
        assertEquals(1, metrics.completed.size());
        assertEquals(0, metrics.active.get());
        assertEquals(RequestOutcome.SUCCESS, metrics.completed.get(0).getOutcome());
        assertSame(metrics, engine.getMetricsCollector());
        assertSame(credentialStore, engine.getCredentialStore());
    }

    @Test
    public void customCredentialStoreFeedsDefaultAuthentication() throws Exception {
        String secret = "store-secret-123456";
        RecordingCredentialStore credentialStore = new RecordingCredentialStore("app1", secret);
        GatewayComponents components = GatewayComponents.builder()
                .credentialStore(credentialStore)
                .build();
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.apis.component.echo.auth", "required");
        GatewayEngine engine = createEngineWithAuth(env, components);

        CallResult result = call(engine, signedGet("component.echo", "{\"name\":\"store\"}",
                "app1", secret, "store-nonce-1"));

        assertEquals(200, result.status());
        assertEquals("svc:store", result.dataString());
        assertEquals(1, credentialStore.getCalls.get());
        assertEquals("app1", credentialStore.lastAppId);
        assertSame(credentialStore, engine.getCredentialStore());
    }

    @Test
    public void customNonceStoreIsUsedByDefaultAuthentication() throws Exception {
        String secret = "env-secret-123456";
        RecordingNonceStore nonceStore = new RecordingNonceStore();
        GatewayComponents components = GatewayComponents.builder()
                .nonceStore(nonceStore)
                .build();
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.auth.apps.app1.secret", secret)
                .withProperty("gateway.apis.component.echo.auth", "required");
        GatewayEngine engine = createEngineWithAuth(env, components);

        MockHttpServletRequest first = signedGet("component.echo", "{\"name\":\"nonce\"}",
                "app1", secret, "custom-nonce-1");
        CallResult firstResult = call(engine, first);
        assertEquals(200, firstResult.status());
        assertEquals("svc:nonce", firstResult.dataString());
        assertEquals(1, nonceStore.calls.get());
        assertEquals("app1:custom-nonce-1", nonceStore.lastKey);
        assertNotNull(nonceStore.lastTtl);
        assertTrue(nonceStore.lastTtl.getSeconds() > 0L);

        MockHttpServletRequest replay = signedGet("component.echo", "{\"name\":\"nonce\"}",
                "app1", secret, "custom-nonce-1");
        CallResult replayResult = call(engine, replay);
        assertEquals(401, replayResult.status());
        assertEquals("401", replayResult.code());
        assertEquals(2, nonceStore.calls.get());
    }

    @Test
    public void customRateLimiterIsUsedAndItsDecisionIsEnforced() throws Exception {
        RecordingRateLimiter rateLimiter = new RecordingRateLimiter(true);
        GatewayComponents components = GatewayComponents.builder()
                .rateLimiter(rateLimiter)
                .build();
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.apis.component.echo.qps", "5")
                .withProperty("gateway.apis.component.echo.burst", "3");
        GatewayEngine engine = createEngine(env, new GatewayProperties(), components);

        CallResult first = call(engine, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"rate\"}}"));
        assertEquals(200, first.status());
        assertEquals("svc:rate", first.dataString());
        assertEquals(1, rateLimiter.calls.get());
        assertEquals(5L, rateLimiter.lastQps);
        assertEquals(3L, rateLimiter.lastBurst);
        assertNotNull(rateLimiter.lastKey);
        assertTrue(rateLimiter.lastKey.contains("component.echo"));
        assertEquals("5", first.response.getHeader("X-RateLimit-Limit"));
        assertEquals("2", first.response.getHeader("X-RateLimit-Remaining"));

        rateLimiter.allowed = false;
        CallResult second = call(engine, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"rate\"}}"));
        assertEquals(429, second.status());
        assertEquals("429", second.code());
        assertEquals("RATE_LIMITED", second.message());
        assertEquals(2, rateLimiter.calls.get());
        assertEquals("5", second.response.getHeader("X-RateLimit-Limit"));
        assertEquals("0", second.response.getHeader("X-RateLimit-Remaining"));
    }

    @Test
    public void customQuotaCounterIsUsedAndItsDecisionIsEnforced() throws Exception {
        RecordingQuotaCounter quotaCounter = new RecordingQuotaCounter(true);
        GatewayComponents components = GatewayComponents.builder()
                .quotaCounter(quotaCounter)
                .build();
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.apis.component.echo.daily-quota", "10");
        GatewayEngine engine = createEngine(env, new GatewayProperties(), components);

        CallResult first = call(engine, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"quota\"}}"));
        assertEquals(200, first.status());
        assertEquals("svc:quota", first.dataString());
        assertEquals(1, quotaCounter.calls.get());
        assertEquals(10L, quotaCounter.lastLimit);
        assertNotNull(quotaCounter.lastKey);
        assertTrue(quotaCounter.lastKey.startsWith("daily:"));
        assertTrue(quotaCounter.lastKey.contains("component.echo"));
        assertTrue(quotaCounter.lastTtlSeconds > 0L);
        assertEquals("10", first.response.getHeader("X-Quota-Limit"));
        assertEquals("9", first.response.getHeader("X-Quota-Remaining"));

        quotaCounter.allowed = false;
        CallResult second = call(engine, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"quota\"}}"));
        assertEquals(429, second.status());
        assertEquals("429", second.code());
        assertEquals("QUOTA_EXCEEDED", second.message());
        assertEquals(2, quotaCounter.calls.get());
    }

    @Test
    public void customConcurrencyLimiterIsUsedAndPermitIsReleased() throws Exception {
        RecordingConcurrencyLimiter concurrencyLimiter = new RecordingConcurrencyLimiter();
        GatewayComponents components = GatewayComponents.builder()
                .concurrencyLimiter(concurrencyLimiter)
                .build();
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.apis.component.echo.max-concurrency", "2");
        GatewayEngine engine = createEngine(env, new GatewayProperties(), components);

        CallResult result = call(engine, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"concurrency\"}}"));

        assertEquals(200, result.status());
        assertEquals("svc:concurrency", result.dataString());
        assertEquals(1, concurrencyLimiter.acquireCalls.get());
        assertTrue(concurrencyLimiter.lastKey.contains("component.echo"));
        assertEquals(2, concurrencyLimiter.lastLimit);
        assertEquals(1, concurrencyLimiter.permits.size());
        RecordingPermit permit = concurrencyLimiter.permits.get(0);
        assertEquals(1, permit.releaseCalls.get());
        assertTrue(permit.isReleased());
    }

    @Test
    public void standaloneDoesNotCreateRedisClientForUnreachableRedisAddress() throws Exception {
        GatewayProperties props = new GatewayProperties();
        props.setMode("standalone");
        props.getRedis().setHost("203.0.113.1");
        props.getRedis().setPort(6399);
        props.getRedis().setTimeout("100ms");
        GatewayEngine engine = createEngine(new MockEnvironment(), props, GatewayComponents.empty());

        assertNull(field(engine, "redisClient"));
        assertNull(field(engine, "redisConcurrencyLimiter"));
        CallResult result = call(engine, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"standalone\"}}"));
        assertEquals(200, result.status());
        assertEquals("svc:standalone", result.dataString());
    }

    @Test
    public void distributedModeSkipsRedisClientWhenAllRedisSpisInjectedAndRefreshDisabled() throws Exception {
        GatewayProperties props = new GatewayProperties();
        props.setMode("distributed");
        props.getConfig().setRefreshInterval("0ms");
        props.getRedis().setHost("203.0.113.1");
        props.getRedis().setPort(6399);
        props.getRedis().setTimeout("100ms");
        GatewayComponents components = GatewayComponents.builder()
                .nonceStore(new RecordingNonceStore())
                .rateLimiter(new RecordingRateLimiter(true))
                .quotaCounter(new RecordingQuotaCounter(true))
                .concurrencyLimiter(new RecordingConcurrencyLimiter())
                .build();
        GatewayEngine engine = createEngine(new MockEnvironment(), props, components);

        assertNull(field(engine, "redisClient"));
        assertNull(field(engine, "redisConcurrencyLimiter"));
        CallResult result = call(engine, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"distributed\"}}"));
        assertEquals(200, result.status());
        assertEquals("svc:distributed", result.dataString());
    }

    @Test
    public void threeArgCreateAndNullComponentsRemainCompatible() throws Exception {
        MockEnvironment env = new MockEnvironment();
        GatewayProperties props = new GatewayProperties();
        props.setMode("standalone");

        GatewayEngine threeArg = GatewayEngine.create(springContext, env, props);
        engines.add(threeArg);
        threeArg.ensureInitialized();
        assertTrue(threeArg.isInitialized());
        assertTrue(threeArg.getMetricsCollector() instanceof InMemoryMetricsCollector);
        assertNotNull(threeArg.getCredentialStore());
        assertFalse(threeArg.getRegistry().all().isEmpty());
        CallResult threeArgResult = call(threeArg, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"three\"}}"));
        assertEquals(200, threeArgResult.status());
        assertEquals("svc:three", threeArgResult.dataString());

        GatewayEngine nullComponents = GatewayEngine.create(springContext, env, props, null);
        engines.add(nullComponents);
        nullComponents.ensureInitialized();
        CallResult nullResult = call(nullComponents, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"null-components\"}}"));
        assertEquals(200, nullResult.status());
        assertEquals("svc:null-components", nullResult.dataString());
    }

    @Test
    public void closeIsIdempotentAndDoesNotStopOrCloseInjectedComponents() throws Exception {
        TrackingMetricsCollector metrics = new TrackingMetricsCollector();
        RecordingConcurrencyLimiter concurrencyLimiter = new RecordingConcurrencyLimiter();
        GatewayComponents components = GatewayComponents.builder()
                .metricsCollector(metrics)
                .concurrencyLimiter(concurrencyLimiter)
                .build();
        GatewayEngine engine = createEngine(new MockEnvironment(), new GatewayProperties(), components);

        engine.close();
        engine.close();

        assertEquals("engine must not stop an injected MetricsCollector", 0, metrics.stopCalls.get());
        assertEquals("engine must not close an injected MetricsCollector", 0, metrics.closeCalls.get());
        assertEquals("engine must not close an injected ConcurrencyLimiter", 0, concurrencyLimiter.closeCalls.get());

        GatewayEngine defaultEngine = createEngine(new MockEnvironment(), new GatewayProperties(),
                GatewayComponents.empty());
        defaultEngine.close();
        defaultEngine.close();
    }

    @Test
    public void defaultImplementationsRegression() throws Exception {
        MockEnvironment env = new MockEnvironment()
                .withProperty("gateway.apis.component.echo.qps", "1")
                .withProperty("gateway.apis.component.echo.burst", "1")
                .withProperty("gateway.apis.component.echo.max-concurrency", "1");
        GatewayEngine engine = createEngine(env, new GatewayProperties(), GatewayComponents.empty());

        CallResult first = call(engine, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"one\"}}"));
        assertEquals(200, first.status());
        assertEquals("svc:one", first.dataString());

        CallResult second = call(engine, jsonPost(
                "{\"method\":\"component.echo\",\"params\":{\"name\":\"two\"}}"));
        assertEquals(429, second.status());
        assertEquals("429", second.code());
        assertEquals("RATE_LIMITED", second.message());

        MetricsCollector metrics = engine.getMetricsCollector();
        assertTrue(metrics instanceof InMemoryMetricsCollector);
        InMemoryMetricsCollector memoryMetrics = (InMemoryMetricsCollector) metrics;
        memoryMetrics.flush();
        MetricsSnapshot snapshot = memoryMetrics.snapshot(60);
        assertEquals(2L, snapshot.getTotalRequests());
        assertEquals(Long.valueOf(1L), snapshot.getOutcomeCounts().get("SUCCESS"));
        assertEquals(Long.valueOf(1L), snapshot.getOutcomeCounts().get("RATE_LIMITED"));
        assertEquals(0, snapshot.getInFlight());
        assertNotNull(engine.getCredentialStore());
    }

    @Configuration
    static class TestApiConfig {
        @Bean
        public TestComponentApi testComponentApi() {
            return new TestComponentApi();
        }
    }

    public static class TestComponentApi {
        @MappingApi("component.echo")
        public String echo(String name) {
            return "svc:" + name;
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

        private String dataString() {
            JsonElement data = json.get("data");
            return data == null || data.isJsonNull() ? null : data.getAsString();
        }
    }

    private static final class StubComponents {
        private final Invoker invoker = new RecordingInvoker();
        private final Authentication authentication = new RecordingAuthentication();
        private final CredentialStore credentialStore = new RecordingCredentialStore("app1", "secret-123456");
        private final MetricsCollector metricsCollector = new TrackingMetricsCollector();
        private final NonceStore nonceStore = new RecordingNonceStore();
        private final RateLimiter rateLimiter = new RecordingRateLimiter(true);
        private final QuotaCounter quotaCounter = new RecordingQuotaCounter(true);
        private final ConcurrencyLimiter concurrencyLimiter = new RecordingConcurrencyLimiter();

        private GatewayComponents build() {
            return GatewayComponents.builder()
                    .invoker(invoker)
                    .authentication(authentication)
                    .credentialStore(credentialStore)
                    .metricsCollector(metricsCollector)
                    .nonceStore(nonceStore)
                    .rateLimiter(rateLimiter)
                    .quotaCounter(quotaCounter)
                    .concurrencyLimiter(concurrencyLimiter)
                    .build();
        }
    }

    private static final class RecordingInvoker implements Invoker {
        private final AtomicInteger calls = new AtomicInteger();
        private ApiDefinition lastDefinition;

        @Override
        public Object invoke(ApiDefinition definition, GatewayContext context) {
            calls.incrementAndGet();
            lastDefinition = definition;
            return "custom-invoker";
        }
    }

    private static final class RecordingAuthentication implements Authentication {
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public AuthResult authenticate(GatewayContext ctx) {
            calls.incrementAndGet();
            return AuthResult.success("app-custom");
        }
    }

    private static final class RecordingCredentialStore implements CredentialStore {
        private final String appId;
        private final String secret;
        private final AtomicInteger getCalls = new AtomicInteger();
        private String lastAppId;

        private RecordingCredentialStore(String appId, String secret) {
            this.appId = appId;
            this.secret = secret;
        }

        @Override
        public AppCredential get(String requestedAppId) {
            getCalls.incrementAndGet();
            lastAppId = requestedAppId;
            if (!appId.equals(requestedAppId)) {
                return null;
            }
            return new AppCredential(appId, secret);
        }
    }

    private static final class TrackingMetricsCollector implements MetricsCollector, AutoCloseable {
        private final AtomicInteger started = new AtomicInteger();
        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger stopCalls = new AtomicInteger();
        private final AtomicInteger closeCalls = new AtomicInteger();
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

        @Override
        public void close() {
            closeCalls.incrementAndGet();
        }
    }

    private static final class RecordingNonceStore implements NonceStore {
        private final AtomicInteger calls = new AtomicInteger();
        private final Set<String> seen = new HashSet<String>();
        private String lastKey;
        private Duration lastTtl;

        @Override
        public boolean saveIfAbsent(String key, Duration ttl) {
            calls.incrementAndGet();
            lastKey = key;
            lastTtl = ttl;
            return seen.add(key);
        }
    }

    private static final class RecordingRateLimiter implements RateLimiter {
        private final AtomicInteger calls = new AtomicInteger();
        private volatile boolean allowed;
        private String lastKey;
        private long lastQps;
        private long lastBurst;

        private RecordingRateLimiter(boolean allowed) {
            this.allowed = allowed;
        }

        @Override
        public RateLimitResult tryAcquire(String key, long qps, long burst) {
            calls.incrementAndGet();
            lastKey = key;
            lastQps = qps;
            lastBurst = burst;
            return new RateLimitResult(allowed, qps, allowed ? Math.max(0L, burst - 1L) : 0L, 1L,
                    allowed ? 0L : 1L);
        }
    }

    private static final class RecordingQuotaCounter implements QuotaCounter {
        private final AtomicInteger calls = new AtomicInteger();
        private volatile boolean allowed;
        private String lastKey;
        private long lastLimit;
        private long lastTtlSeconds;

        private RecordingQuotaCounter(boolean allowed) {
            this.allowed = allowed;
        }

        @Override
        public QuotaResult tryConsume(String key, long limit, long ttlSeconds) {
            calls.incrementAndGet();
            lastKey = key;
            lastLimit = limit;
            lastTtlSeconds = ttlSeconds;
            return new QuotaResult(allowed, limit, 1L, allowed ? Math.max(0L, limit - 1L) : 0L, ttlSeconds);
        }
    }

    private static final class RecordingConcurrencyLimiter implements ConcurrencyLimiter, AutoCloseable {
        private final AtomicInteger acquireCalls = new AtomicInteger();
        private final AtomicInteger closeCalls = new AtomicInteger();
        private final List<RecordingPermit> permits = new ArrayList<RecordingPermit>();
        private String lastKey;
        private int lastLimit;

        @Override
        public ConcurrencyPermit tryAcquire(String key, int limit, long waitTimeoutMs) {
            acquireCalls.incrementAndGet();
            lastKey = key;
            lastLimit = limit;
            RecordingPermit permit = new RecordingPermit();
            permits.add(permit);
            return permit;
        }

        @Override
        public void close() {
            closeCalls.incrementAndGet();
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
}
