package org.hrf.demo;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.hrf.Authentication;
import org.hrf.gateway.core.GatewayComponents;
import org.hrf.gateway.core.GatewayEngine;
import org.hrf.gateway.core.annotation.MappingApi;
import org.hrf.gateway.core.autoconfigure.GatewayAutoConfiguration;
import org.hrf.gateway.core.metrics.InMemoryMetricsCollector;
import org.hrf.gateway.model.AccessRecord;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.AuthResult;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.MetricsSnapshot;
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
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class GatewayAutoConfigurationComponentsTests {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GatewayAutoConfiguration.class));

    private static MockHttpServletRequest jsonPost(String body) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setMethod("POST");
        request.setRequestURI("/api");
        request.setContentType("application/json; charset=UTF-8");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private static MockHttpServletResponse handle(GatewayEngine engine, String body) throws Exception {
        MockHttpServletRequest request = jsonPost(body);
        MockHttpServletResponse response = new MockHttpServletResponse();
        engine.handle(request, response);
        return response;
    }

    private static String responseData(MockHttpServletResponse response) throws Exception {
        JsonElement parsed = new JsonParser().parse(response.getContentAsString());
        assertTrue(parsed.isJsonObject());
        return parsed.getAsJsonObject().get("data").getAsString();
    }

    private static String collectMessages(Throwable failure) {
        StringBuilder sb = new StringBuilder();
        Throwable current = failure;
        while (current != null) {
            sb.append(current.getClass().getName()).append(": ").append(current.getMessage()).append('\n');
            current = current.getCause();
        }
        return sb.toString();
    }

    @Test
    public void collectsAllEightCustomSpiBeansIntoComponentsAndEngine() throws Exception {
        runner.withUserConfiguration(AllCustomSpiConfig.class)
                .withPropertyValues("gateway.auth.enabled=true")
                .run(context -> {
                    assertNull("context failed: " + context.getStartupFailure(), context.getStartupFailure());
                    GatewayComponents components = context.getBean(GatewayComponents.class);
                    assertSame(context.getBean(Invoker.class), components.getInvoker());
                    assertSame(context.getBean(Authentication.class), components.getAuthentication());
                    assertSame(context.getBean(CredentialStore.class), components.getCredentialStore());
                    assertSame(context.getBean(MetricsCollector.class), components.getMetricsCollector());
                    assertSame(context.getBean(NonceStore.class), components.getNonceStore());
                    assertSame(context.getBean(RateLimiter.class), components.getRateLimiter());
                    assertSame(context.getBean(QuotaCounter.class), components.getQuotaCounter());
                    assertSame(context.getBean(ConcurrencyLimiter.class), components.getConcurrencyLimiter());

                    GatewayEngine engine = context.getBean(GatewayEngine.class);
                    assertSame(context.getBean(MetricsCollector.class), engine.getMetricsCollector());
                    assertSame(context.getBean(CredentialStore.class), engine.getCredentialStore());

                    MockHttpServletResponse response = handle(engine,
                            "{\"method\":\"boot.echo\",\"params\":{\"name\":\"bean\"}}");
                    assertEquals(200, response.getStatus());
                    assertEquals("custom-invoker", responseData(response));
                    StubInvoker invoker = (StubInvoker) context.getBean(Invoker.class);
                    StubAuthentication authentication = (StubAuthentication) context.getBean(Authentication.class);
                    assertEquals(1, invoker.calls.get());
                    assertEquals(1, authentication.calls.get());
                });
    }

    @Test
    public void userDefinedGatewayComponentsBeanOverridesAutoCollection() throws Exception {
        runner.withUserConfiguration(UserComponentsConfig.class).run(context -> {
            assertNull("context failed: " + context.getStartupFailure(), context.getStartupFailure());
            GatewayComponents components = context.getBean(GatewayComponents.class);
            StubInvoker selectedInvoker = (StubInvoker) components.getInvoker();
            StubInvoker individualInvoker = (StubInvoker) context.getBean(Invoker.class);
            assertSame(selectedInvoker, components.getInvoker());

            GatewayEngine engine = context.getBean(GatewayEngine.class);
            MockHttpServletResponse response = handle(engine,
                    "{\"method\":\"boot.echo\",\"params\":{\"name\":\"override\"}}");
            assertEquals(200, response.getStatus());
            assertEquals("from-user-components", responseData(response));
            assertEquals(1, selectedInvoker.calls.get());
            assertEquals("individual Invoker bean must not be collected when user supplies GatewayComponents",
                    0, individualInvoker.calls.get());
        });
    }

    @Test
    public void noCustomBeansStartsSuccessfullyWithDefaultImplementations() throws Exception {
        runner.withUserConfiguration(BootApiConfig.class).run(context -> {
            assertNull("context failed: " + context.getStartupFailure(), context.getStartupFailure());
            GatewayComponents components = context.getBean(GatewayComponents.class);
            assertNull(components.getInvoker());
            assertNull(components.getAuthentication());
            assertNull(components.getCredentialStore());
            assertNull(components.getMetricsCollector());
            assertNull(components.getNonceStore());
            assertNull(components.getRateLimiter());
            assertNull(components.getQuotaCounter());
            assertNull(components.getConcurrencyLimiter());

            GatewayEngine engine = context.getBean(GatewayEngine.class);
            assertTrue(engine.getMetricsCollector() instanceof InMemoryMetricsCollector);
            assertNotNull(engine.getCredentialStore());
            MockHttpServletResponse response = handle(engine,
                    "{\"method\":\"boot.echo\",\"params\":{\"name\":\"default\"}}");
            assertEquals(200, response.getStatus());
            assertEquals("svc:default", responseData(response));
        });
    }

    @Test
    public void duplicateSpiBeansFailWithClearMessage() {
        runner.withUserConfiguration(DuplicateInvokerConfig.class).run(context -> {
            Throwable failure = context.getStartupFailure();
            assertNotNull("expected duplicate Invoker beans to fail startup", failure);
            String messages = collectMessages(failure);
            assertTrue("failure should identify duplicate Invoker beans: " + messages,
                    messages.contains("Invoker") && messages.contains("firstInvoker")
                            && messages.contains("secondInvoker"));
        });
    }

    @Configuration
    static class BootApiConfig {
        @Bean
        public BootApiService bootApiService() {
            return new BootApiService();
        }
    }

    @Configuration
    static class AllCustomSpiConfig extends BootApiConfig {
        @Bean
        public Invoker customInvoker() {
            return new StubInvoker("custom-invoker");
        }

        @Bean
        public Authentication customAuthentication() {
            return new StubAuthentication();
        }

        @Bean
        public CredentialStore customCredentialStore() {
            return new StubCredentialStore();
        }

        @Bean
        public MetricsCollector customMetricsCollector() {
            return new StubMetricsCollector();
        }

        @Bean
        public NonceStore customNonceStore() {
            return new StubNonceStore();
        }

        @Bean
        public RateLimiter customRateLimiter() {
            return new StubRateLimiter();
        }

        @Bean
        public QuotaCounter customQuotaCounter() {
            return new StubQuotaCounter();
        }

        @Bean
        public ConcurrencyLimiter customConcurrencyLimiter() {
            return new StubConcurrencyLimiter();
        }
    }

    @Configuration
    static class UserComponentsConfig extends BootApiConfig {
        @Bean
        public Invoker individualInvoker() {
            return new StubInvoker("individual-invoker");
        }

        @Bean
        public GatewayComponents userGatewayComponents() {
            return GatewayComponents.builder()
                    .invoker(new StubInvoker("from-user-components"))
                    .build();
        }
    }

    @Configuration
    static class DuplicateInvokerConfig extends BootApiConfig {
        @Bean
        public Invoker firstInvoker() {
            return new StubInvoker("first");
        }

        @Bean
        public Invoker secondInvoker() {
            return new StubInvoker("second");
        }
    }

    public static class BootApiService {
        @MappingApi("boot.echo")
        public String echo(String name) {
            return "svc:" + name;
        }
    }

    private static class StubInvoker implements Invoker {
        private final String result;
        private final AtomicInteger calls = new AtomicInteger();

        private StubInvoker(String result) {
            this.result = result;
        }

        @Override
        public Object invoke(ApiDefinition definition, GatewayContext context) {
            calls.incrementAndGet();
            return result;
        }
    }

    private static final class StubAuthentication implements Authentication {
        private final AtomicInteger calls = new AtomicInteger();

        @Override
        public AuthResult authenticate(GatewayContext ctx) {
            calls.incrementAndGet();
            return AuthResult.success("boot-app");
        }
    }

    private static final class StubCredentialStore implements CredentialStore {
        @Override
        public AppCredential get(String appId) {
            return null;
        }
    }

    private static final class StubMetricsCollector implements MetricsCollector {
        private final AtomicInteger started = new AtomicInteger();
        private final AtomicInteger completed = new AtomicInteger();
        private final AtomicInteger stopCalls = new AtomicInteger();

        @Override
        public void requestStarted() {
            started.incrementAndGet();
        }

        @Override
        public void requestCompleted(AccessRecord record) {
            completed.incrementAndGet();
        }

        @Override
        public MetricsSnapshot snapshot(int windowSeconds) {
            return new MetricsSnapshot();
        }

        @Override
        public List<AccessRecord> recentLogs(int limit) {
            return Collections.emptyList();
        }

        @Override
        public void stop() {
            stopCalls.incrementAndGet();
        }
    }

    private static final class StubNonceStore implements NonceStore {
        @Override
        public boolean saveIfAbsent(String key, Duration ttl) {
            return true;
        }
    }

    private static final class StubRateLimiter implements RateLimiter {
        @Override
        public RateLimitResult tryAcquire(String key, long qps, long burst) {
            return new RateLimitResult(true, qps, Math.max(0L, burst - 1L), 1L, 0L);
        }
    }

    private static final class StubQuotaCounter implements QuotaCounter {
        @Override
        public QuotaResult tryConsume(String key, long limit, long ttlSeconds) {
            return new QuotaResult(true, limit, 1L, Math.max(0L, limit - 1L), ttlSeconds);
        }
    }

    private static final class StubConcurrencyLimiter implements ConcurrencyLimiter {
        @Override
        public ConcurrencyPermit tryAcquire(String key, int limit, long waitTimeoutMs) {
            return new StubPermit();
        }
    }

    private static final class StubPermit implements ConcurrencyPermit {
        private volatile boolean released;

        @Override
        public void release() {
            released = true;
        }

        @Override
        public boolean isReleased() {
            return released;
        }
    }
}
