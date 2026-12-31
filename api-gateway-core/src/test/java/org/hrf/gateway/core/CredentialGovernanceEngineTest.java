package org.hrf.gateway.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.gateway.core.admin.AdminApiException;
import org.hrf.gateway.core.admin.CredentialAdminService;
import org.hrf.gateway.core.admin.CredentialView;
import org.hrf.gateway.core.annotation.MappingApi;
import org.hrf.gateway.core.auth.CachingCredentialStore;
import org.hrf.gateway.core.auth.DynamicCredentialStore;
import org.hrf.gateway.core.auth.HmacSignatureUtil;
import org.hrf.gateway.core.auth.LocalNonceStore;
import org.hrf.gateway.core.auth.SignatureAuthentication;
import org.hrf.gateway.core.config.GatewayProperties;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.model.AuthResult;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.spi.AppCredential;
import org.hrf.gateway.spi.CredentialStore;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class CredentialGovernanceEngineTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String PARAMS = "{\"id\":\"42\"}";

    private Path tempDir;
    private AnnotationConfigApplicationContext springContext;
    private final List<GatewayEngine> engines = new ArrayList<GatewayEngine>();

    @Before
    public void setUp() throws Exception {
        tempDir = Files.createTempDirectory("gateway-cred-engine-test-");
        springContext = new AnnotationConfigApplicationContext(TestApiConfig.class);
    }

    @After
    public void tearDown() throws Exception {
        for (GatewayEngine engine : engines) {
            try {
                engine.close();
            } catch (RuntimeException ignored) {
            }
        }
        engines.clear();
        if (springContext != null) {
            springContext.close();
        }
        deleteRecursively(tempDir);
    }

    private static void deleteRecursively(Path path) throws Exception {
        if (path == null || !Files.exists(path)) {
            return;
        }
        if (Files.isDirectory(path)) {
            java.io.File[] children = path.toFile().listFiles();
            if (children != null) {
                for (java.io.File child : children) {
                    deleteRecursively(child.toPath());
                }
            }
        }
        Files.deleteIfExists(path);
    }

    private GatewayEngine createEngine(MockEnvironment env, GatewayProperties props,
                                       GatewayComponents components) {
        GatewayEngine engine = GatewayEngine.create(springContext, env, props, components);
        engine.ensureInitialized();
        engines.add(engine);
        return engine;
    }

    private static JsonObject json(String raw) {
        return new JsonParser().parse(raw).getAsJsonObject();
    }

    private static AdminApiException expectAdminError(int status, Runnable action) {
        try {
            action.run();
            fail("expected AdminApiException with status " + status);
            return null;
        } catch (AdminApiException e) {
            assertEquals(status, e.getHttpStatus());
            return e;
        }
    }

    @Test
    public void refreshConfigReplacesConfigButKeepsDynamicOverridesAndTombstones() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("gateway.auth.apps.cfg-a.secret", "cfg-a-secret-123456");
        env.setProperty("gateway.auth.apps.cfg-a.allowed-apis", "api.a");
        env.setProperty("gateway.auth.apps.cfg-b.secret", "cfg-b-secret-123456");
        GatewayProperties props = new GatewayProperties();
        props.getAuth().setEnabled(true);

        GatewayEngine engine = createEngine(env, props, GatewayComponents.empty());
        CredentialStore store = engine.getCredentialStore();
        assertTrue(store instanceof CachingCredentialStore);
        CredentialAdminService service = engine.getCredentialAdminService();
        assertNotNull(store.get("cfg-a"));
        assertEquals("cfg-a-secret-123456", store.get("cfg-a").getSecret());

        CredentialView updated = service.update("cfg-a", false,
                Arrays.asList("api.b"), null);
        assertEquals("DYNAMIC", updated.getSource());
        assertEquals("DISABLED", updated.getStatus());
        assertEquals(Collections.singletonList("api.b"), updated.getAllowedApis());

        service.create("dyn-a", "dyn-secret-1234567", true, null, 0L);
        CredentialView revoked = service.revoke("cfg-b");
        assertEquals("REVOKED", revoked.getStatus());

        env.setProperty("gateway.auth.apps.cfg-a.secret", "cfg-a-new-secret-123456");
        env.setProperty("gateway.auth.apps.cfg-a.allowed-apis", "api.x");
        env.setProperty("gateway.auth.apps.cfg-b.secret", "cfg-b-new-secret-123456");
        env.setProperty("gateway.auth.apps.cfg-c.secret", "cfg-c-secret-123456");
        assertTrue(engine.refreshConfig());

        AppCredential cfgA = store.get("cfg-a");
        assertNotNull(cfgA);
        assertEquals("dynamic override must keep original secret", "cfg-a-secret-123456",
                cfgA.getSecret());
        assertFalse(cfgA.isEnabled());
        assertEquals(Collections.singletonList("api.b"),
                new ArrayList<String>(cfgA.getAllowedApis()));
        assertEquals(0L, cfgA.getExpiresAt());
        CredentialView cfgAView = service.detail("cfg-a");
        assertEquals("DYNAMIC", cfgAView.getSource());
        assertEquals("DISABLED", cfgAView.getStatus());
        assertEquals(Collections.singletonList("api.b"), cfgAView.getAllowedApis());

        AppCredential dynA = store.get("dyn-a");
        assertNotNull(dynA);
        assertEquals("dyn-secret-1234567", dynA.getSecret());
        assertEquals("DYNAMIC", service.detail("dyn-a").getSource());

        assertNull("tombstone must survive config refresh", store.get("cfg-b"));
        CredentialView cfgBView = service.detail("cfg-b");
        assertEquals("REVOKED", cfgBView.getStatus());
        assertEquals("DYNAMIC", cfgBView.getSource());

        AppCredential cfgC = store.get("cfg-c");
        assertNotNull(cfgC);
        assertEquals("cfg-c-secret-123456", cfgC.getSecret());
        CredentialView cfgCView = service.detail("cfg-c");
        assertEquals("CONFIG", cfgCView.getSource());
        assertEquals(0L, cfgCView.getUpdatedAt());
        assertEquals("ACTIVE", cfgCView.getStatus());

        assertTrue(engine.refreshConfig());
        assertNull(store.get("cfg-b"));
        assertEquals("cfg-a-secret-123456", store.get("cfg-a").getSecret());
        assertFalse(store.get("cfg-a").isEnabled());
    }

    @Test
    public void refreshConfigInvalidatesNegativeCredentialCache() {
        MockEnvironment env = new MockEnvironment();
        GatewayProperties props = new GatewayProperties();
        props.getAuth().setEnabled(true);
        GatewayEngine engine = createEngine(env, props, GatewayComponents.empty());
        assertTrue(engine.getCredentialStore() instanceof CachingCredentialStore);

        AtomicLong clock = new AtomicLong(NOW);
        AuthClient client = new AuthClient(engine.getCredentialStore(),
                engine.getSettingsHolder(), clock);
        AuthResult before = client.authenticate("cfg-new", "cfg-new-secret-123456");
        assertFalse(before.isSuccess());
        assertEquals(ErrorCode.UNAUTHORIZED, before.getErrorCode());

        env.setProperty("gateway.auth.apps.cfg-new.secret", "cfg-new-secret-123456");
        assertTrue(engine.refreshConfig());

        AuthResult after = client.authenticate("cfg-new", "cfg-new-secret-123456");
        assertTrue("refreshConfig must invalidate cached negative lookups", after.isSuccess());
        assertEquals("cfg-new", after.getAppId());
        CredentialView view = engine.getCredentialAdminService().detail("cfg-new");
        assertEquals("CONFIG", view.getSource());
        assertEquals("ACTIVE", view.getStatus());
    }

    @Test
    public void zeroCacheSecondsSkipsWrapperAndMutationsAreImmediate() {
        GatewayProperties props = new GatewayProperties();
        props.getAuth().setEnabled(true);
        props.getAuth().setCredentialCacheSeconds(0L);
        GatewayEngine engine = createEngine(new MockEnvironment(), props, GatewayComponents.empty());
        CredentialStore store = engine.getCredentialStore();
        assertTrue(store instanceof DynamicCredentialStore);
        assertFalse(store instanceof CachingCredentialStore);
        CredentialAdminService service = engine.getCredentialAdminService();
        assertNotNull(service);

        AtomicLong clock = new AtomicLong(NOW);
        AuthClient client = new AuthClient(store, engine.getSettingsHolder(), clock);

        service.create("zero-app", "zero-secret-123456", true, null, 0L);
        assertTrue(client.authenticate("zero-app", "zero-secret-123456").isSuccess());

        service.update("zero-app", false, null, null);
        AuthResult disabled = client.authenticate("zero-app", "zero-secret-123456");
        assertFalse(disabled.isSuccess());
        assertEquals(ErrorCode.UNAUTHORIZED, disabled.getErrorCode());

        service.update("zero-app", true, null, null);
        assertTrue(client.authenticate("zero-app", "zero-secret-123456").isSuccess());

        Map<String, Object> rotated = service.rotate("zero-app",
                json("{\"secret\":\"zero-rotated-secret-123456\"}"));
        assertEquals("zero-rotated-secret-123456", rotated.get("secret"));
        assertFalse(client.authenticate("zero-app", "zero-secret-123456").isSuccess());
        assertTrue(client.authenticate("zero-app", "zero-rotated-secret-123456").isSuccess());

        service.revoke("zero-app");
        assertFalse(client.authenticate("zero-app", "zero-rotated-secret-123456").isSuccess());
        assertNull(store.get("zero-app"));
    }

    @Test
    public void customCredentialStoreInjectionBypassesStateFileAndUsesExternalSource() {
        Path statePath = tempDir.resolve("should-not-exist.json");
        GatewayProperties props = new GatewayProperties();
        props.getAuth().setEnabled(true);
        props.getAuth().setStateFile(statePath.toString());
        props.getAuth().setEncryptionKey("");

        final AppCredential external = new AppCredential("ext-app", "ext-secret-123456", true,
                new LinkedHashSet<String>(Arrays.asList("api.ext")), 0L);
        CredentialStore custom = new CredentialStore() {
            @Override
            public AppCredential get(String appId) {
                return "ext-app".equals(appId) ? external : null;
            }

            @Override
            public List<AppCredential> list() {
                return Collections.singletonList(external);
            }
        };
        GatewayComponents components = GatewayComponents.builder()
                .credentialStore(custom)
                .build();
        GatewayEngine engine = createEngine(new MockEnvironment(), props, components);
        assertSame(custom, engine.getCredentialStore());
        assertFalse("injected store must not read or write the state file", Files.exists(statePath));
        CredentialAdminService service = engine.getCredentialAdminService();

        CredentialView detail = service.detail("ext-app");
        assertEquals("EXTERNAL", detail.getSource());
        assertEquals("ACTIVE", detail.getStatus());
        List<CredentialView> listed = service.list();
        assertEquals(1, listed.size());
        assertEquals("EXTERNAL", listed.get(0).getSource());

        AdminApiException failure = expectAdminError(501,
                () -> service.create("new-app", "new-secret-123456", true, null, 0L));
        assertTrue(failure.getMessage().contains("read-only"));
        expectAdminError(501, () -> service.rotate("ext-app"));
        expectAdminError(501, () -> service.update("ext-app", false, null, null));
        expectAdminError(501, () -> service.revoke("ext-app"));
        assertFalse(Files.exists(statePath));
        assertNotNull(custom.get("ext-app"));
    }

    private static final class AuthClient {
        private final SignatureAuthentication authentication;
        private final AtomicLong clock;
        private final AtomicLong sequence = new AtomicLong();

        private AuthClient(CredentialStore store, SettingsHolder holder, AtomicLong clock) {
            this.clock = clock;
            this.authentication = new SignatureAuthentication(store,
                    new LocalNonceStore(() -> clock.get()), holder, () -> clock.get());
        }

        private AuthResult authenticate(String appId, String secret) {
            long now = clock.get();
            String timestamp = String.valueOf(now / 1000L);
            String nonce = "nonce-" + sequence.incrementAndGet();
            String api = "test.echo";
            String signature = HmacSignatureUtil.sign(secret, appId, timestamp, nonce, api, PARAMS);
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.addHeader(HmacSignatureUtil.HEADER_APP_ID, appId);
            request.addHeader(HmacSignatureUtil.HEADER_TIMESTAMP, timestamp);
            request.addHeader(HmacSignatureUtil.HEADER_NONCE, nonce);
            request.addHeader(HmacSignatureUtil.HEADER_SIGNATURE, signature);
            GatewayContext context = new GatewayContext(request, new MockHttpServletResponse(), "req");
            context.setApiName(api);
            context.setRawParams(PARAMS);
            return authentication.authenticate(context);
        }
    }

    @Configuration
    static class TestApiConfig {
        @Bean
        public TestApi testApi() {
            return new TestApi();
        }
    }

    public static class TestApi {
        @MappingApi("test.echo")
        public String echo(String id) {
            return "id:" + id;
        }
    }
}
