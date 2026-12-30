package org.hrf.gateway.core.registry;

import org.hrf.gateway.core.annotation.MappingApi;
import org.hrf.gateway.core.config.ApiRuleConfig;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.LimitConfig;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.AuthMode;
import org.hrf.gateway.model.ParamRule;
import org.junit.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SpringApiScannerTest {

    @Test
    public void scansAnnotatedMethodsMergesRulesAndDiscoversParamNames() {
        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(OneServiceConfig.class);
        try {
            SpringApiScanner scanner = new SpringApiScanner(ctx);
            java.util.Map<String, SpringApiScanner.ScannedMethod> scanned = scanner.scanAnnotated();
            assertTrue(scanned.containsKey("org.hrf.user"));
            assertTrue(scanned.containsKey("implicitName"));

            GatewaySettings settings = new GatewaySettings();
            LimitConfig defaults = new LimitConfig();
            defaults.setQps(100L);
            defaults.setBurst(100L);
            defaults.setTimeoutMs(3000L);
            settings.setDefaults(defaults);
            ApiRuleConfig rule = new ApiRuleConfig("org.hrf.user");
            LimitConfig limits = new LimitConfig();
            limits.setQps(10L);
            limits.setMaxConcurrency(5);
            rule.getLimits().mergeFrom(limits);
            rule.setAuthMode(AuthMode.REQUIRED);
            rule.getParamRules().put("id", new ParamRule().setRequired(true));
            settings.getApiRules().put("org.hrf.user", rule);

            List<ApiDefinition> defs = scanner.buildDefinitions(scanned, settings);
            ApiDefinition user = null;
            for (ApiDefinition def : defs) {
                if ("org.hrf.user".equals(def.getApiName())) {
                    user = def;
                }
            }
            assertNotNull(user);
            assertEquals(Long.valueOf(10L), user.getQps());
            assertEquals(Long.valueOf(100L), user.getBurst());
            assertEquals(Integer.valueOf(5), user.getMaxConcurrency());
            assertEquals(3000L, user.getTimeoutMs());
            assertEquals(AuthMode.REQUIRED, user.getAuthMode());
            assertEquals("id", user.getParams().get(0).getName());
            assertTrue(user.getParamRules().get("id").isRequired());
        } finally {
            ctx.close();
        }
    }

    @Test
    public void duplicateApiNamesFailAtStartup() {
        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext(DuplicateConfig.class);
        try {
            new SpringApiScanner(ctx).scanAnnotated();
            fail("expected duplicate api failure");
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("Duplicate"));
        } finally {
            ctx.close();
        }
    }

    @Configuration
    static class OneServiceConfig {
        @Bean
        public OneService oneService() {
            return new OneService();
        }
    }

    @Configuration
    static class DuplicateConfig {
        @Bean
        public FirstDup firstDup() {
            return new FirstDup();
        }

        @Bean
        public SecondDup secondDup() {
            return new SecondDup();
        }
    }

    public static class OneService {
        @MappingApi("org.hrf.user")
        public String getUser(String id) {
            return id;
        }

        @MappingApi
        public String implicitName() {
            return "implicit";
        }
    }

    public static class FirstDup {
        @MappingApi("dup.api")
        public String a() {
            return "a";
        }
    }

    public static class SecondDup {
        @MappingApi("dup.api")
        public String b() {
            return "b";
        }
    }
}
