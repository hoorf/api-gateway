package org.hrf.demo;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.gateway.core.GatewayEngine;
import org.hrf.gateway.core.admin.AdminApiException;
import org.hrf.gateway.core.auth.CachingCredentialStore;
import org.hrf.gateway.core.auth.DynamicCredentialStore;
import org.hrf.gateway.core.autoconfigure.GatewayAutoConfiguration;
import org.hrf.gateway.core.config.GatewaySettings;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class AuthGovernanceAutoConfigurationTests {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GatewayAutoConfiguration.class))
            .withUserConfiguration(EmptyConfig.class);

    private Path tempDir;

    @Before
    public void setUp() throws Exception {
        tempDir = Files.createTempDirectory("gateway-boot-governance-test-");
    }

    @After
    public void tearDown() throws Exception {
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

    private static JsonObject json(String raw) {
        return new JsonParser().parse(raw).getAsJsonObject();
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

    private void assertStartupFailure(String messagePart, String... properties) {
        runner.withPropertyValues(properties).run(context -> {
            Throwable failure = context.getStartupFailure();
            assertNotNull("expected startup failure containing '" + messagePart + "'", failure);
            String chain = messageChain(failure);
            assertTrue("expected startup failure to contain '" + messagePart + "' but was: " + chain,
                    chain.contains(messagePart));
        });
    }

    @Test
    public void bindsGovernancePropertiesIntoEngineSettingsAndDynamicStore() {
        final Path statePath = tempDir.resolve("boot-state.json");
        final String configuredStateFile = statePath.toString().replace('\\', '/');
        final String shortSecret = "0123456789012345678901234567890";
        final String validSecret = "01234567890123456789012345678901";
        assertEquals(31, shortSecret.length());
        assertEquals(32, validSecret.length());

        runner.withPropertyValues(
                "gateway.auth.state-file=" + configuredStateFile,
                "gateway.auth.encryption-key=boot-key",
                "gateway.auth.credential-cache-seconds=0",
                "gateway.auth.secret-min-length=32",
                "gateway.admin.enabled=true",
                "gateway.admin.token=boot-admin-token")
                .run(context -> {
                    assertNull("context failed: " + context.getStartupFailure(),
                            context.getStartupFailure());
                    GatewayEngine engine = context.getBean(GatewayEngine.class);
                    GatewaySettings settings = engine.getSettingsHolder().get();
                    assertEquals(configuredStateFile, settings.getStateFile());
                    assertEquals("boot-key", settings.getEncryptionKey());
                    assertEquals(0L, settings.getCredentialCacheSeconds());
                    assertEquals(32, settings.getSecretMinLength());

                    assertTrue(engine.getCredentialStore() instanceof DynamicCredentialStore);
                    assertFalse(engine.getCredentialStore() instanceof CachingCredentialStore);
                    assertNotNull(engine.getCredentialAdminService());
                    assertNotNull(context.getBean("gatewayAdminServletRegistration"));
                    assertFalse(Files.exists(statePath));

                    try {
                        engine.getCredentialAdminService().create(json(
                                "{\"appId\":\"boot-app\",\"secret\":\"" + shortSecret + "\"}"));
                        fail("expected secret-min-length=32 to be enforced");
                    } catch (AdminApiException e) {
                        assertEquals(400, e.getHttpStatus());
                        assertTrue(e.getMessage().contains("minimum length is 32"));
                    }
                    assertFalse(Files.exists(statePath));

                    Map<String, Object> created = engine.getCredentialAdminService().create(json(
                            "{\"appId\":\"boot-app\",\"secret\":\"" + validSecret + "\"}"));
                    assertEquals(validSecret, created.get("secret"));
                    assertTrue(Files.exists(statePath));
                    String content = new String(Files.readAllBytes(statePath), StandardCharsets.UTF_8);
                    assertFalse(content.contains(validSecret));
                    assertTrue(content.contains("secretEnc"));
                });
    }

    @Test
    public void positiveCacheSecondsWrapsDynamicStoreInCacheAndAdminIsOptional() {
        runner.withPropertyValues("gateway.auth.credential-cache-seconds=7").run(context -> {
            assertNull("context failed: " + context.getStartupFailure(), context.getStartupFailure());
            GatewayEngine engine = context.getBean(GatewayEngine.class);
            assertTrue(engine.getCredentialStore() instanceof CachingCredentialStore);
            assertTrue(engine.getCredentialStore().isWritable());
            assertTrue(engine.getCredentialStore().list().isEmpty());
            assertFalse(context.containsBean("gatewayAdminServletRegistration"));
            assertFalse(Files.exists(tempDir.resolve("boot-state.json")));
        });
    }

    @Test
    public void invalidGovernancePropertiesFailStartup() throws Exception {
        assertStartupFailure("credential-cache-seconds",
                "gateway.auth.credential-cache-seconds=-1");
        assertStartupFailure("secret-min-length",
                "gateway.auth.secret-min-length=7");
        assertStartupFailure("secret-min-length",
                "gateway.auth.secret-min-length=257");
        assertStartupFailure("encryption-key",
                "gateway.auth.state-file=" + tempDir.resolve("no-key.json").toString().replace('\\', '/'));

        Path invalidJson = tempDir.resolve("invalid.json");
        String invalidContent = "{ this is not json";
        Files.write(invalidJson, invalidContent.getBytes(StandardCharsets.UTF_8));
        assertStartupFailure("credential state",
                "gateway.auth.state-file=" + invalidJson.toString().replace('\\', '/'),
                "gateway.auth.encryption-key=boot-key");
        assertEquals(invalidContent, new String(Files.readAllBytes(invalidJson),
                StandardCharsets.UTF_8));

        Path badVersion = tempDir.resolve("bad-version.json");
        String badVersionContent = "{\"version\":9,\"records\":[]}";
        Files.write(badVersion, badVersionContent.getBytes(StandardCharsets.UTF_8));
        assertStartupFailure("Unsupported credential state file version: 9",
                "gateway.auth.state-file=" + badVersion.toString().replace('\\', '/'),
                "gateway.auth.encryption-key=boot-key");
    }

    @Test
    public void adminServletRegistrationIsWiredWithEngineCredentialService() {
        runner.withPropertyValues(
                "gateway.admin.enabled=true",
                "gateway.admin.token=boot-admin-token",
                "gateway.auth.credential-cache-seconds=0")
                .run(context -> {
                    assertNull("context failed: " + context.getStartupFailure(),
                            context.getStartupFailure());
                    GatewayEngine engine = context.getBean(GatewayEngine.class);
                    assertNotNull(engine.getCredentialAdminService());
                    GatewaySettings settings = engine.getSettingsHolder().get();
                    assertTrue(settings.getAdmin().isEnabled());
                    assertEquals("boot-admin-token", settings.getAdmin().getToken());
                    assertNotNull(context.getBean("gatewayAdminServletRegistration"));
                });
    }

    @Configuration
    static class EmptyConfig {
    }
}
