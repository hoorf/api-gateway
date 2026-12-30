package org.hrf.gateway.core.config;

import org.hrf.gateway.core.auth.AesGcmCipher;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.AuthMode;
import org.hrf.gateway.model.InvokeType;
import org.hrf.gateway.spi.AppCredential;
import org.junit.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class RuleConfigLoaderTest {

    private GatewayProperties properties() {
        GatewayProperties props = new GatewayProperties();
        props.setMode("distributed");
        props.getAuth().setEnabled(true);
        props.getAuth().setClockSkew("300s");
        props.getAuth().setNonceTtl("600s");
        props.getAuth().setEncryptionKey("enc-key");
        props.getDefaults().setQps(100L);
        props.getDefaults().setBurst(200L);
        props.getDefaults().setDailyQuota(100000L);
        props.getDefaults().setMaxConcurrency(50);
        props.getDefaults().setTimeout("3000ms");
        props.getRedis().setLeaseTtl("45s");
        props.getRedis().setHeartbeatInterval("15s");
        props.getConfig().setRefreshInterval("0ms");
        return props;
    }

    @Test
    public void loadsDottedApiRulesParamsCredentialsAndDurationUnits() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("gateway.apis.org.hrf.user.auth", "required");
        env.setProperty("gateway.apis.org.hrf.user.qps", "10");
        env.setProperty("gateway.apis.org.hrf.user.burst", "20");
        env.setProperty("gateway.apis.org.hrf.user.daily-quota", "10000");
        env.setProperty("gateway.apis.org.hrf.user.max-concurrency", "5");
        env.setProperty("gateway.apis.org.hrf.user.timeout", "1500ms");
        env.setProperty("gateway.apis.org.hrf.user.params.id.required", "true");
        env.setProperty("gateway.apis.org.hrf.user.params.id.type", "string");
        env.setProperty("gateway.apis.org.hrf.user.params.id.pattern", "[0-9]+");
        env.setProperty("gateway.apis.org.hrf.user.params.id.max-length", "8");
        env.setProperty("gateway.auth.apps.app1.secret", "plain-secret");
        env.setProperty("gateway.auth.apps.app1.allowed-apis", "org.hrf.user,org.hrf.add");
        env.setProperty("gateway.apps.app1.monthly-quota", "50");
        env.setProperty("gateway.app-apis.app1.org.hrf.user.daily-quota", "5");
        env.setProperty("gateway.apis.remote.echo.invoke-type", "remote");
        env.setProperty("gateway.apis.remote.echo.remote-url", "http://localhost:9001/echo,http://localhost:9002/echo");
        env.setProperty("gateway.apis.remote.echo.remote-retries", "2");

        RuleConfigLoader loader = new RuleConfigLoader(env, properties());
        GatewaySettings settings = loader.load(Arrays.asList("org.hrf.user"));

        assertTrue(settings.isDistributed());
        assertTrue(settings.isAuthEnabled());
        assertEquals(300L, settings.getClockSkewSeconds());
        assertEquals(600L, settings.getNonceTtlSeconds());
        assertEquals(3000L, settings.getDefaults().getTimeoutMs().longValue());
        assertEquals(45000L, settings.getRedis().getLeaseTtlMs());
        assertEquals(15000L, settings.getRedis().getHeartbeatIntervalMs());

        ApiRuleConfig rule = settings.apiRule("org.hrf.user");
        assertNotNull(rule);
        assertEquals(AuthMode.REQUIRED, rule.getAuthMode());
        assertEquals(Long.valueOf(10L), rule.getLimits().getQps());
        assertEquals(Long.valueOf(20L), rule.getLimits().getBurst());
        assertEquals(Long.valueOf(10000L), rule.getLimits().getDailyQuota());
        assertEquals(Integer.valueOf(5), rule.getLimits().getMaxConcurrency());
        assertEquals(Long.valueOf(1500L), rule.getLimits().getTimeoutMs());
        assertTrue(rule.getParamRules().get("id").isRequired());
        assertEquals("string", rule.getParamRules().get("id").getType());
        assertEquals("[0-9]+", rule.getParamRules().get("id").getPattern());
        assertEquals(Integer.valueOf(8), rule.getParamRules().get("id").getMaxLength());

        AppCredential credential = settings.getCredentials().get("app1");
        assertNotNull(credential);
        assertEquals("plain-secret", credential.getSecret());
        assertTrue(credential.isAuthorizedFor("org.hrf.add"));
        assertTrue(!credential.isAuthorizedFor("other"));

        assertEquals(Long.valueOf(50L), settings.appRule("app1").getMonthlyQuota());
        assertEquals(Long.valueOf(5L), settings.appApiRule("app1", "org.hrf.user").getDailyQuota());

        ApiRuleConfig remote = settings.apiRule("remote.echo");
        assertNotNull(remote);
        assertEquals(InvokeType.REMOTE_HTTP, remote.getInvokeType());
        assertEquals(2, remote.getRemoteUrls().size());
        assertEquals(Integer.valueOf(2), remote.getRemoteRetries());

        ApiDefinition def = new ApiDefinition("org.hrf.user");
        LimitConfig effective = settings.resolveLimits(def, "app1");
        assertEquals(Long.valueOf(10L), effective.getQps());
        assertEquals(Long.valueOf(50L), effective.getMonthlyQuota());
        assertEquals(Long.valueOf(5L), effective.getDailyQuota());
        // API-level rule still applies to app2, while defaults apply to APIs without rules.
        assertEquals(Long.valueOf(10000L), settings.resolveLimits(def, "app2").getDailyQuota());
        ApiDefinition other = new ApiDefinition("other.api");
        assertEquals(Long.valueOf(100000L), settings.resolveLimits(other, "app2").getDailyQuota());
    }

    @Test
    public void decryptsEncryptedCredentialAndSupportsSecretRevocationConfig() {
        MockEnvironment env = new MockEnvironment();
        String encrypted = AesGcmCipher.encrypt("hidden-secret", "enc-key");
        env.setProperty("gateway.auth.apps.app2.secret-encrypted", encrypted);
        env.setProperty("gateway.auth.apps.app2.enabled", "true");
        env.setProperty("gateway.auth.apps.app3.secret", "s3");
        env.setProperty("gateway.auth.apps.app3.enabled", "false");
        env.setProperty("gateway.auth.apps.app3.expires-at", "1700000000000");

        GatewaySettings settings = new RuleConfigLoader(env, properties()).load();
        assertEquals("hidden-secret", settings.getCredentials().get("app2").getSecret());
        AppCredential disabled = settings.getCredentials().get("app3");
        assertNotNull(disabled);
        assertTrue(!disabled.isEnabled());
        assertEquals(1700000000000L, disabled.getExpiresAt());
        assertTrue(!disabled.isUsable(1700000000001L));
        assertNull(settings.getCredentials().get("missing"));
    }

    @Test
    public void parsesDurationVariants() {
        assertEquals(3000L, RuleConfigLoader.parseDurationMs("3000ms", 1L, "k"));
        assertEquals(300000L, RuleConfigLoader.parseDurationMs("300s", 1L, "k"));
        assertEquals(120000L, RuleConfigLoader.parseDurationMs("2m", 1000L, "k"));
        assertEquals(2L, RuleConfigLoader.parseDurationMs("2ms", 1000L, "k"));
        assertEquals(60000L, RuleConfigLoader.parseDurationMs("60", 1000L, "k"));
        assertEquals(1500L, RuleConfigLoader.parseDurationMs("1500", 1L, "k"));
    }

    @Test
    public void configOnlyRemoteApiDetectedByScannerSettings() {
        MockEnvironment env = new MockEnvironment();
        env.setProperty("gateway.apis.remote.only.remote-url", "http://localhost:8080/x");
        GatewaySettings settings = new RuleConfigLoader(env, properties()).load();
        assertNotNull(settings.apiRule("remote.only"));
        assertEquals(1, settings.apiRule("remote.only").getRemoteUrls().size());
        assertNull(settings.apiRule("remote.only").getInvokeType());
    }
}
