package org.hrf.gateway.core.config;

import org.hrf.gateway.spi.AppCredential;
import org.junit.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class AuthGovernanceConfigTest {

    @Test
    public void defaultsMatchP02Contract() {
        GatewayProperties properties = new GatewayProperties();
        GatewayProperties.Auth auth = properties.getAuth();
        assertEquals("", auth.getStateFile());
        assertEquals("", auth.getEncryptionKey());
        assertEquals(60L, auth.getCredentialCacheSeconds());
        assertEquals(16, auth.getSecretMinLength());

        GatewaySettings settings = new GatewaySettings();
        assertEquals("", settings.getStateFile());
        assertEquals("", settings.getCredentialStateFile());
        assertEquals(60L, settings.getCredentialCacheSeconds());
        assertEquals(16, settings.getSecretMinLength());
    }

    @Test
    public void loaderPropagatesGovernanceSettingsAndCredentials() {
        GatewayProperties properties = new GatewayProperties();
        properties.getAuth().setEnabled(true);
        properties.getAuth().setStateFile("/tmp/gateway-credentials.json");
        properties.getAuth().setEncryptionKey("key-1");
        properties.getAuth().setCredentialCacheSeconds(15L);
        properties.getAuth().setSecretMinLength(32);
        MockEnvironment env = new MockEnvironment();
        env.setProperty("gateway.auth.apps.app1.secret", "secret-1234567890");

        GatewaySettings settings = new RuleConfigLoader(env, properties).load();

        assertTrue(settings.isAuthEnabled());
        assertEquals("/tmp/gateway-credentials.json", settings.getStateFile());
        assertEquals("/tmp/gateway-credentials.json", settings.getCredentialStateFile());
        assertEquals("key-1", settings.getEncryptionKey());
        assertEquals(15L, settings.getCredentialCacheSeconds());
        assertEquals(32, settings.getSecretMinLength());
        AppCredential credential = settings.getCredentials().get("app1");
        assertNotNull(credential);
        assertEquals("secret-1234567890", credential.getSecret());
    }

    @Test
    public void loaderAcceptsBoundaryValuesAndNormalizesNullStateFile() {
        for (long cacheSeconds : new long[]{0L, 1L, 60L, 3600L}) {
            GatewayProperties properties = new GatewayProperties();
            properties.getAuth().setCredentialCacheSeconds(cacheSeconds);
            GatewaySettings settings = new RuleConfigLoader(new MockEnvironment(), properties).load();
            assertEquals(cacheSeconds, settings.getCredentialCacheSeconds());
        }
        for (int minLength : new int[]{8, 16, 32, 256}) {
            GatewayProperties properties = new GatewayProperties();
            properties.getAuth().setSecretMinLength(minLength);
            GatewaySettings settings = new RuleConfigLoader(new MockEnvironment(), properties).load();
            assertEquals(minLength, settings.getSecretMinLength());
        }

        GatewayProperties nullState = new GatewayProperties();
        nullState.getAuth().setStateFile(null);
        GatewaySettings settings = new RuleConfigLoader(new MockEnvironment(), nullState).load();
        assertEquals("", settings.getStateFile());
        assertEquals("", settings.getCredentialStateFile());
        assertFalse(settings.getCredentialCacheSeconds() < 0L);
    }

    @Test
    public void loaderRejectsInvalidCacheSecondsAndSecretMinLength() {
        final MockEnvironment env = new MockEnvironment();

        GatewayProperties negativeCache = new GatewayProperties();
        negativeCache.getAuth().setCredentialCacheSeconds(-1L);
        expectIllegalArgument("credential-cache-seconds", () ->
                new RuleConfigLoader(env, negativeCache).load());

        GatewayProperties minCache = new GatewayProperties();
        minCache.getAuth().setCredentialCacheSeconds(Long.MIN_VALUE);
        expectIllegalArgument("credential-cache-seconds", () ->
                new RuleConfigLoader(env, minCache).load());

        for (int invalid : new int[]{7, 0, -5, 257, Integer.MAX_VALUE}) {
            GatewayProperties properties = new GatewayProperties();
            properties.getAuth().setSecretMinLength(invalid);
            expectIllegalArgument("secret-min-length", () ->
                    new RuleConfigLoader(env, properties).load());
        }
    }

    private static void expectIllegalArgument(String messagePart, Runnable action) {
        try {
            action.run();
            fail("expected IllegalArgumentException containing '" + messagePart + "'");
        } catch (IllegalArgumentException e) {
            assertNotNull(e.getMessage());
            assertTrue("message should contain '" + messagePart + "' but was '" + e.getMessage() + "'",
                    e.getMessage().contains(messagePart));
        }
    }
}
