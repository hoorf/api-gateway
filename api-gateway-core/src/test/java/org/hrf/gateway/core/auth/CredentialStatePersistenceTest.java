package org.hrf.gateway.core.auth;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.gateway.core.GatewayEngine;
import org.hrf.gateway.core.admin.AdminApiException;
import org.hrf.gateway.core.admin.AdminAuditEvent;
import org.hrf.gateway.core.admin.AdminAuditSink;
import org.hrf.gateway.core.admin.CredentialAdminService;
import org.hrf.gateway.core.admin.CredentialView;
import org.hrf.gateway.core.annotation.MappingApi;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class CredentialStatePersistenceTest {

    private static final long NOW = 1_700_000_000_000L;
    private static final String PARAMS = "{\"id\":\"42\"}";

    private Path tempDir;
    private AnnotationConfigApplicationContext springContext;
    private final List<GatewayEngine> engines = new ArrayList<GatewayEngine>();
    private final AtomicLong authSequence = new AtomicLong();

    @Before
    public void setUp() throws Exception {
        tempDir = Files.createTempDirectory("gateway-cred-state-test-");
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

    private GatewayEngine createEngine(MockEnvironment env, GatewayProperties props) {
        GatewayEngine engine = GatewayEngine.create(springContext, env, props);
        engine.ensureInitialized();
        engines.add(engine);
        return engine;
    }

    private static GatewayProperties props(String stateFile, String encryptionKey, long cacheSeconds) {
        GatewayProperties props = new GatewayProperties();
        props.getAuth().setEnabled(true);
        props.getAuth().setStateFile(stateFile);
        props.getAuth().setEncryptionKey(encryptionKey);
        props.getAuth().setCredentialCacheSeconds(cacheSeconds);
        return props;
    }

    private static JsonObject json(String raw) {
        return new JsonParser().parse(raw).getAsJsonObject();
    }

    private static CredentialView findView(List<CredentialView> views, String appId) {
        for (CredentialView view : views) {
            if (appId.equals(view.getAppId())) {
                return view;
            }
        }
        return null;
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

    private static void expectIllegalState(String messagePart, Runnable action) {
        try {
            action.run();
            fail("expected IllegalStateException containing '" + messagePart + "'");
        } catch (IllegalStateException e) {
            String chain = messageChain(e);
            assertTrue("expected message chain to contain '" + messagePart + "' but was: " + chain,
                    chain.contains(messagePart));
        }
    }

    private void expectStartupFailure(MockEnvironment env, GatewayProperties props,
                                      String messagePart) {
        GatewayEngine engine = null;
        try {
            engine = GatewayEngine.create(springContext, env, props);
            engine.ensureInitialized();
            fail("expected startup failure containing '" + messagePart + "'");
        } catch (RuntimeException e) {
            String chain = messageChain(e);
            assertTrue("expected message chain to contain '" + messagePart + "' but was: " + chain,
                    chain.contains(messagePart));
        } finally {
            if (engine != null) {
                engine.close();
            }
        }
    }

    private static String messageChain(Throwable failure) {
        StringBuilder sb = new StringBuilder();
        Throwable current = failure;
        while (current != null) {
            sb.append(current.getClass().getName()).append(": ").append(current.getMessage()).append('\n');
            current = current.getCause();
        }
        return sb.toString();
    }

    private static void write(Path path, String content) throws Exception {
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        Files.write(path, content.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static JsonObject findRecord(JsonObject root, String appId) {
        JsonArray records = root.getAsJsonArray("records");
        for (int i = 0; i < records.size(); i++) {
            JsonObject record = records.get(i).getAsJsonObject();
            if (appId.equals(record.get("appId").getAsString())) {
                return record;
            }
        }
        return null;
    }

    private AuthResult authenticate(CredentialStore store, SettingsHolder holder,
                                    String appId, String secret) {
        long now = NOW;
        String timestamp = String.valueOf(now / 1000L);
        String nonce = "nonce-" + authSequence.incrementAndGet();
        String api = "api.a";
        String signature = HmacSignatureUtil.sign(secret, appId, timestamp, nonce, api, PARAMS);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HmacSignatureUtil.HEADER_APP_ID, appId);
        request.addHeader(HmacSignatureUtil.HEADER_TIMESTAMP, timestamp);
        request.addHeader(HmacSignatureUtil.HEADER_NONCE, nonce);
        request.addHeader(HmacSignatureUtil.HEADER_SIGNATURE, signature);
        GatewayContext context = new GatewayContext(request, new MockHttpServletResponse(), "req");
        context.setApiName(api);
        context.setRawParams(PARAMS);
        SignatureAuthentication authentication = new SignatureAuthentication(store,
                new LocalNonceStore(() -> now), holder, () -> now);
        return authentication.authenticate(context);
    }

    @Test
    public void fileStateStoreEncryptsSecretsAndRoundTripsTombstones() throws Exception {
        Path path = tempDir.resolve("nested").resolve("credentials.json");
        FileCredentialStateStore fileStore = new FileCredentialStateStore(path, "enc-key-1");
        assertTrue(fileStore.load().isEmpty());
        assertFalse(Files.exists(path));

        Set<String> apis = new LinkedHashSet<String>(Arrays.asList("api.a", "api.b"));
        Map<String, DynamicRecord> records = new LinkedHashMap<String, DynamicRecord>();
        records.put("app-a", new DynamicRecord("app-a", "plain-secret-a-123456", true, apis,
                123456L, false, 111L));
        records.put("app-b", new DynamicRecord("app-b", "plain-secret-b-123456", false,
                Collections.<String>emptySet(), 0L, false, 222L));
        records.put("app-tomb", new DynamicRecord("app-tomb", null, false,
                Collections.<String>emptySet(), 0L, true, 333L));
        fileStore.save(records);

        assertTrue(Files.exists(path));
        String content = read(path);
        assertFalse(content.contains("plain-secret-a-123456"));
        assertFalse(content.contains("plain-secret-b-123456"));
        assertTrue(content.contains("\"secretEnc\""));
        assertTrue(content.contains("\"version\""));
        assertTrue(content.contains("\"app-a\""));
        JsonObject root = new JsonParser().parse(content).getAsJsonObject();
        assertEquals(1, root.get("version").getAsInt());
        assertEquals(3, root.getAsJsonArray("records").size());
        JsonObject aJson = findRecord(root, "app-a");
        assertNotNull(aJson);
        String secretEnc = aJson.get("secretEnc").getAsString();
        assertFalse(secretEnc.isEmpty());
        assertFalse(secretEnc.contains("plain-secret-a-123456"));
        JsonObject tombJson = findRecord(root, "app-tomb");
        assertNotNull(tombJson);
        assertTrue(tombJson.get("secretEnc").isJsonNull());
        assertTrue(tombJson.get("revoked").getAsBoolean());

        Map<String, DynamicRecord> loaded = fileStore.load();
        assertEquals(3, loaded.size());
        DynamicRecord loadedA = loaded.get("app-a");
        assertNotNull(loadedA);
        assertEquals("app-a", loadedA.getAppId());
        assertEquals("plain-secret-a-123456", loadedA.getSecret());
        assertTrue(loadedA.isEnabled());
        assertEquals(apis, loadedA.getAllowedApis());
        assertEquals(123456L, loadedA.getExpiresAt());
        assertFalse(loadedA.isRevoked());
        assertEquals(111L, loadedA.getUpdatedAt());
        DynamicRecord loadedB = loaded.get("app-b");
        assertFalse(loadedB.isEnabled());
        assertEquals("plain-secret-b-123456", loadedB.getSecret());
        DynamicRecord loadedTomb = loaded.get("app-tomb");
        assertTrue(loadedTomb.isRevoked());
        assertNull(loadedTomb.getSecret());
        assertEquals(333L, loadedTomb.getUpdatedAt());

        Map<String, DynamicRecord> replacement = new LinkedHashMap<String, DynamicRecord>();
        replacement.put("app-a", new DynamicRecord("app-a", "plain-secret-new-123456", true, apis,
                999L, false, 444L));
        fileStore.save(replacement);
        String replacedContent = read(path);
        assertFalse(replacedContent.contains("plain-secret-a-123456"));
        assertFalse(replacedContent.contains("plain-secret-new-123456"));
        Map<String, DynamicRecord> reloaded = fileStore.load();
        assertEquals(1, reloaded.size());
        assertEquals("plain-secret-new-123456", reloaded.get("app-a").getSecret());
        assertEquals(999L, reloaded.get("app-a").getExpiresAt());
        assertEquals(444L, reloaded.get("app-a").getUpdatedAt());
    }

    @Test
    public void fileStateStoreRejectsMissingKeyMalformedJsonBadVersionAndBadCiphertext() throws Exception {
        Path path = tempDir.resolve("bad-state.json");
        expectIllegalState("encryption-key", () -> new FileCredentialStateStore(path, null).load());
        expectIllegalState("encryption-key", () -> new FileCredentialStateStore(path, "  ").load());
        expectIllegalState("encryption-key", () -> new FileCredentialStateStore(path, null)
                .save(new LinkedHashMap<String, DynamicRecord>()));

        write(path, "");
        expectIllegalState("credential state", () -> new FileCredentialStateStore(path, "key").load());
        write(path, "{ this is not json");
        expectIllegalState("credential state", () -> new FileCredentialStateStore(path, "key").load());
        write(path, "[]");
        expectIllegalState("credential state", () -> new FileCredentialStateStore(path, "key").load());
        write(path, "{\"records\":[]}");
        expectIllegalState("credential state", () -> new FileCredentialStateStore(path, "key").load());
        write(path, "{\"version\":2,\"records\":[]}");
        expectIllegalState("Unsupported credential state file version: 2",
                () -> new FileCredentialStateStore(path, "key").load());
        write(path, "{\"version\":\"1\",\"records\":[]}");
        expectIllegalState("credential state", () -> new FileCredentialStateStore(path, "key").load());
        write(path, "{\"version\":1}");
        expectIllegalState("credential state", () -> new FileCredentialStateStore(path, "key").load());
        write(path, "{\"version\":1,\"records\":[{\"appId\":\"app-a\",\"enabled\":true,"
                + "\"allowedApis\":[],\"expiresAt\":0,\"revoked\":false,\"updatedAt\":1}]}");
        expectIllegalState("secretEnc", () -> new FileCredentialStateStore(path, "key").load());
        write(path, "{\"version\":1,\"records\":[{\"appId\":\"app-a\",\"secretEnc\":\"not-base64!!\","
                + "\"enabled\":true,\"allowedApis\":[],\"expiresAt\":0,\"revoked\":false,"
                + "\"updatedAt\":1}]}");
        expectIllegalState("decrypt", () -> new FileCredentialStateStore(path, "key").load());

        String encryptedWithOtherKey = AesGcmCipher.encrypt("secret-value-123456", "other-key");
        write(path, "{\"version\":1,\"records\":[{\"appId\":\"app-a\",\"secretEnc\":\""
                + encryptedWithOtherKey + "\",\"enabled\":true,\"allowedApis\":[],\"expiresAt\":0,"
                + "\"revoked\":false,\"updatedAt\":1}]}");
        expectIllegalState("decrypt", () -> new FileCredentialStateStore(path, "wrong-key").load());

        Path directoryPath = tempDir.resolve("is-a-directory");
        Files.createDirectories(directoryPath);
        expectIllegalState("directory", () -> new FileCredentialStateStore(directoryPath, "key").load());

        Path blocker = tempDir.resolve("blocker-file");
        write(blocker, "x");
        Path blockedStatePath = blocker.resolve("state.json");
        FileCredentialStateStore blockedStore = new FileCredentialStateStore(blockedStatePath, "key");
        expectIllegalState("persist", () -> blockedStore.save(
                Collections.singletonMap("app-a", new DynamicRecord("app-a", "secret-1234567890",
                        true, Collections.<String>emptySet(), 0L, false, 1L))));
    }

    @Test
    public void engineMemoryModeDoesNotPersistOrCreateStateFile() {
        MockEnvironment env = new MockEnvironment();
        GatewayEngine engine1 = createEngine(env, props("", "", 0L));
        CredentialAdminService service1 = engine1.getCredentialAdminService();
        service1.create("mem-app", "mem-secret-123456", true, null, 0L);
        assertNotNull(engine1.getCredentialStore().get("mem-app"));
        assertTrue(engine1.getCredentialStore() instanceof DynamicCredentialStore);
        assertEquals("no state file may be created in memory mode", 0, tempDir.toFile().listFiles().length);

        engine1.close();
        GatewayEngine engine2 = createEngine(new MockEnvironment(), props("", "", 0L));
        assertNull(engine2.getCredentialStore().get("mem-app"));
        AdminApiException missing = expectAdminError(404,
                () -> engine2.getCredentialAdminService().detail("mem-app"));
        assertTrue(missing.getMessage().contains("credential not found"));
        assertEquals(0, tempDir.toFile().listFiles().length);

        GatewayEngine whitespace = createEngine(new MockEnvironment(), props("   ", "", 0L));
        assertNotNull(whitespace.getCredentialAdminService());
        assertTrue(whitespace.getCredentialStore() instanceof DynamicCredentialStore);
        assertEquals(0, tempDir.toFile().listFiles().length);
    }

    @Test
    public void engineStateFileRoundTripRestoresSecretsAndTombstonesAcrossRestart() throws Exception {
        Path statePath = tempDir.resolve("state").resolve("credentials.json");
        MockEnvironment env = new MockEnvironment();
        env.setProperty("gateway.auth.apps.cfg-tombstone.secret", "config-tomb-secret-123456");
        GatewayProperties props = props(statePath.toString(), "persist-key-1", 0L);

        GatewayEngine engine1 = createEngine(env, props);
        CredentialStore store1 = engine1.getCredentialStore();
        CredentialAdminService service1 = engine1.getCredentialAdminService();
        assertNotNull("config credential should exist before revocation", store1.get("cfg-tombstone"));

        String initialSecret = "initial-secret-1234567890";
        String rotatedSecret = "rotated-secret-1234567890";
        String revokedSecret = "revoked-secret-1234567890";
        service1.create("dyn-app", initialSecret, true,
                Arrays.asList("api.a", "api.b"), 0L);
        service1.rotate("dyn-app", json("{\"secret\":\"" + rotatedSecret + "\"}"));
        service1.create("dyn-revoked", revokedSecret, true, null, 0L);
        service1.revoke("dyn-revoked");
        Map<String, Object> autoCreated = service1.create("auto-app", null, true, null, 0L);
        String autoSecret = (String) autoCreated.get("secret");
        assertNotNull(autoSecret);
        service1.revoke("cfg-tombstone");
        assertNull(store1.get("cfg-tombstone"));

        assertTrue(Files.exists(statePath));
        String content = read(statePath);
        assertFalse(content.contains(initialSecret));
        assertFalse(content.contains(rotatedSecret));
        assertFalse(content.contains(revokedSecret));
        assertFalse(content.contains(autoSecret));
        assertFalse(content.contains("config-tomb-secret-123456"));
        assertTrue(content.contains("\"secretEnc\""));
        JsonObject root = new JsonParser().parse(content).getAsJsonObject();
        assertEquals(1, root.get("version").getAsInt());
        assertEquals(4, root.getAsJsonArray("records").size());
        JsonObject dynJson = findRecord(root, "dyn-app");
        assertNotNull(dynJson);
        assertFalse(dynJson.get("secretEnc").getAsString().isEmpty());
        assertTrue(findRecord(root, "dyn-revoked").get("revoked").getAsBoolean());
        assertTrue(findRecord(root, "dyn-revoked").get("secretEnc").isJsonNull());
        assertTrue(findRecord(root, "cfg-tombstone").get("revoked").getAsBoolean());

        engine1.close();
        GatewayEngine engine2 = createEngine(env, props);
        CredentialStore store2 = engine2.getCredentialStore();
        CredentialAdminService service2 = engine2.getCredentialAdminService();

        AppCredential restored = store2.get("dyn-app");
        assertNotNull(restored);
        assertEquals(rotatedSecret, restored.getSecret());
        assertTrue(restored.isEnabled());
        assertEquals(new LinkedHashSet<String>(Arrays.asList("api.a", "api.b")),
                new LinkedHashSet<String>(restored.getAllowedApis()));
        assertEquals(0L, restored.getExpiresAt());
        assertEquals(CredentialStatus.ACTIVE, ((DynamicCredentialStore) store2).entry("dyn-app").getStatus());

        AuthResult rotatedAuth = authenticate(store2, engine2.getSettingsHolder(), "dyn-app",
                rotatedSecret);
        assertTrue(rotatedAuth.isSuccess());
        AuthResult initialAuth = authenticate(store2, engine2.getSettingsHolder(), "dyn-app",
                initialSecret);
        assertFalse(initialAuth.isSuccess());
        assertEquals(ErrorCode.UNAUTHORIZED, initialAuth.getErrorCode());
        AuthResult autoAuth = authenticate(store2, engine2.getSettingsHolder(), "auto-app", autoSecret);
        assertTrue(autoAuth.isSuccess());

        assertNull(store2.get("cfg-tombstone"));
        CredentialView tombView = service2.detail("cfg-tombstone");
        assertEquals("REVOKED", tombView.getStatus());
        assertEquals("DYNAMIC", tombView.getSource());
        assertNull(store2.get("dyn-revoked"));
        assertEquals("REVOKED", service2.detail("dyn-revoked").getStatus());
        List<CredentialView> active = service2.list();
        assertEquals(2, active.size());
        assertNotNull(findView(active, "dyn-app"));
        assertNotNull(findView(active, "auto-app"));
        assertNull(findView(active, "cfg-tombstone"));
        List<CredentialView> all = service2.list(true);
        assertEquals(4, all.size());
        assertNotNull(findView(all, "cfg-tombstone"));
        assertNotNull(findView(all, "dyn-revoked"));

        Map<String, Object> recreated = service2.create("dyn-revoked",
                "recreated-secret-123456", true, null, 0L);
        assertEquals("ACTIVE", recreated.get("status"));
        assertEquals("recreated-secret-123456", store2.get("dyn-revoked").getSecret());
        String finalContent = read(statePath);
        assertTrue(finalContent.contains("\"dyn-revoked\""));
        assertFalse(finalContent.contains("recreated-secret-123456"));
    }

    @Test
    public void stateFileTombstoneBlocksConfigAfterRefreshAndRestart() throws Exception {
        Path statePath = tempDir.resolve("tombstone-state.json");
        MockEnvironment env = new MockEnvironment();
        env.setProperty("gateway.auth.apps.cfg-a.secret", "cfg-secret-aaaa-123456");
        GatewayProperties props = props(statePath.toString(), "persist-key-2", 0L);

        GatewayEngine engine1 = createEngine(env, props);
        CredentialAdminService service1 = engine1.getCredentialAdminService();
        assertNotNull(engine1.getCredentialStore().get("cfg-a"));
        service1.revoke("cfg-a");
        assertNull(engine1.getCredentialStore().get("cfg-a"));

        env.setProperty("gateway.auth.apps.cfg-a.secret", "cfg-secret-bbbb-123456");
        assertTrue(engine1.refreshConfig());
        assertNull("refreshConfig must not revive a tombstone", engine1.getCredentialStore().get("cfg-a"));
        assertEquals("REVOKED", service1.detail("cfg-a").getStatus());
        assertEquals("DYNAMIC", service1.detail("cfg-a").getSource());
        assertNull(findView(service1.list(), "cfg-a"));
        assertNotNull(findView(service1.list(true), "cfg-a"));

        engine1.close();
        GatewayEngine engine2 = createEngine(env, props);
        CredentialAdminService service2 = engine2.getCredentialAdminService();
        assertNull("tombstone must load before config on restart",
                engine2.getCredentialStore().get("cfg-a"));
        assertEquals("REVOKED", service2.detail("cfg-a").getStatus());
        assertEquals("DYNAMIC", service2.detail("cfg-a").getSource());
        assertNull(findView(service2.list(), "cfg-a"));
        assertNotNull(findView(service2.list(true), "cfg-a"));
    }

    @Test
    public void engineStartupFailsOnMissingKeyInvalidJsonBadVersionAndDecryptFailure()
            throws Exception {
        Path statePath = tempDir.resolve("startup-failure-state.json");
        MockEnvironment env = new MockEnvironment();

        expectStartupFailure(env, props(statePath.toString(), "", 0L), "encryption-key");
        assertFalse(Files.exists(statePath));
        expectStartupFailure(env, props(statePath.toString(), "   ", 0L), "encryption-key");

        String malformed = "{ this is not valid json";
        write(statePath, malformed);
        expectStartupFailure(env, props(statePath.toString(), "key-1", 0L), "credential state");
        assertEquals(malformed, read(statePath));

        String badVersion = "{\"version\":2,\"records\":[]}";
        write(statePath, badVersion);
        expectStartupFailure(env, props(statePath.toString(), "key-1", 0L),
                "Unsupported credential state file version: 2");
        assertEquals(badVersion, read(statePath));

        String missingSecretEnc = "{\"version\":1,\"records\":[{\"appId\":\"app-a\","
                + "\"enabled\":true,\"allowedApis\":[],\"expiresAt\":0,\"revoked\":false,"
                + "\"updatedAt\":1}]}";
        write(statePath, missingSecretEnc);
        expectStartupFailure(env, props(statePath.toString(), "key-1", 0L), "secretEnc");
        assertEquals(missingSecretEnc, read(statePath));

        String encryptedWithOtherKey = AesGcmCipher.encrypt("secret-value-123456", "other-key");
        String decryptFailure = "{\"version\":1,\"records\":[{\"appId\":\"app-a\",\"secretEnc\":\""
                + encryptedWithOtherKey + "\",\"enabled\":true,\"allowedApis\":[],\"expiresAt\":0,"
                + "\"revoked\":false,\"updatedAt\":1}]}";
        write(statePath, decryptFailure);
        expectStartupFailure(env, props(statePath.toString(), "expected-key", 0L), "decrypt");
        assertEquals(decryptFailure, read(statePath));
    }

    @Test
    public void stateStoreWriteFailureReturns500AndLeavesMemoryAndCacheUnchanged() throws Exception {
        FailingStateStore stateStore = new FailingStateStore();
        Map<String, AppCredential> initial = new LinkedHashMap<String, AppCredential>();
        initial.put("cfg-app", new AppCredential("cfg-app", "cfg-secret-stable-123456", true,
                new LinkedHashSet<String>(Collections.singletonList("api.a")), 0L));
        DynamicCredentialStore store = new DynamicCredentialStore(initial, stateStore);
        CachingCredentialStore cache = new CachingCredentialStore(store, 60);
        CredentialAdminService service = new CredentialAdminService(store, cache,
                new NoopAuditSink(), 16);

        AppCredential primed = cache.get("cfg-app");
        assertNotNull(primed);
        assertEquals("cfg-secret-stable-123456", primed.getSecret());

        String failCreateSecret = "new-secret-fail-123456";
        AdminApiException createFailure = expectAdminError(500, () -> service.create("fail-app",
                failCreateSecret, true, null, 0L));
        assertEquals("500", createFailure.getCode());
        assertEquals("STATE_PERSIST_FAILED", createFailure.getMessage());
        assertFalse(createFailure.getMessage().contains(failCreateSecret));
        assertNull(store.get("fail-app"));
        assertNull(cache.get("fail-app"));
        assertEquals(1, store.entries(true).size());

        AdminApiException updateFailure = expectAdminError(500,
                () -> service.update("cfg-app", false, null, null));
        assertEquals("STATE_PERSIST_FAILED", updateFailure.getMessage());
        assertTrue(store.get("cfg-app").isEnabled());
        assertTrue(cache.get("cfg-app").isEnabled());
        assertEquals("cfg-secret-stable-123456", store.get("cfg-app").getSecret());
        assertEquals(CredentialSource.CONFIG, store.entry("cfg-app").getSource());
        assertEquals(1, store.entries(true).size());

        String failRotateSecret = "rotated-fail-secret-123456";
        AdminApiException rotateFailure = expectAdminError(500, () -> service.rotate("cfg-app",
                json("{\"secret\":\"" + failRotateSecret + "\"}")));
        assertEquals("STATE_PERSIST_FAILED", rotateFailure.getMessage());
        assertEquals("cfg-secret-stable-123456", store.get("cfg-app").getSecret());
        assertEquals("cfg-secret-stable-123456", cache.get("cfg-app").getSecret());
        assertFalse(rotateFailure.getMessage().contains(failRotateSecret));

        AdminApiException revokeFailure = expectAdminError(500, () -> service.revoke("cfg-app"));
        assertEquals("STATE_PERSIST_FAILED", revokeFailure.getMessage());
        assertNotNull(store.get("cfg-app"));
        assertNotNull(cache.get("cfg-app"));
        assertEquals("ACTIVE", service.detail("cfg-app").getStatus());
        assertEquals(1, store.entries(true).size());
        assertTrue(stateStore.saveCalls >= 4);

        stateStore.fail = false;
        Map<String, Object> ok = service.create("ok-app", "ok-secret-123456", true, null, 0L);
        assertEquals("ok-secret-123456", ok.get("secret"));
        assertNotNull(store.get("ok-app"));
        assertNotNull(cache.get("ok-app"));
        assertNotNull(stateStore.lastSaved);
        assertTrue(stateStore.lastSaved.containsKey("ok-app"));
        assertFalse(stateStore.lastSaved.containsKey("fail-app"));

        Path blocker = tempDir.resolve("blocked-parent");
        write(blocker, "x");
        FileCredentialStateStore blockedFileStore = new FileCredentialStateStore(
                blocker.resolve("state.json"), "key-1");
        DynamicCredentialStore fileBacked = new DynamicCredentialStore(
                Collections.singletonMap("cfg-app", new AppCredential("cfg-app",
                        "file-cfg-secret-123456")), blockedFileStore);
        CredentialAdminService fileService = new CredentialAdminService(fileBacked,
                new NoopAuditSink(), 16);
        AdminApiException fileFailure = expectAdminError(500, () -> fileService.create(
                "blocked-app", "blocked-secret-123456", true, null, 0L));
        assertEquals("STATE_PERSIST_FAILED", fileFailure.getMessage());
        assertNull(fileBacked.get("blocked-app"));
        assertNotNull(fileBacked.get("cfg-app"));
        assertEquals(CredentialSource.CONFIG, fileBacked.entry("cfg-app").getSource());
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

    private static final class NoopAuditSink implements AdminAuditSink {
        @Override
        public void record(AdminAuditEvent event) {
        }
    }

    private static final class FailingStateStore implements CredentialStateStore {
        private boolean fail = true;
        private int saveCalls;
        private Map<String, DynamicRecord> lastSaved;

        @Override
        public Map<String, DynamicRecord> load() {
            return new LinkedHashMap<String, DynamicRecord>();
        }

        @Override
        public void save(Map<String, DynamicRecord> records) {
            saveCalls++;
            if (fail) {
                throw new IllegalStateException("simulated disk failure");
            }
            lastSaved = new LinkedHashMap<String, DynamicRecord>(records);
        }
    }
}
