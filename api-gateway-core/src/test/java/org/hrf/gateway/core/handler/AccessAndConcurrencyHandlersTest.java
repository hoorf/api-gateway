package org.hrf.gateway.core.handler;

import org.hrf.gateway.core.config.ApiRuleConfig;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.LimitConfig;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.core.limit.LocalConcurrencyLimiter;
import org.hrf.gateway.core.limit.LocalQuotaCounter;
import org.hrf.gateway.core.limit.LocalRateLimiter;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AccessAndConcurrencyHandlersTest {

    private GatewayContext context(String api, String appId, MockHttpServletResponse response) {
        GatewayContext ctx = new GatewayContext(new MockHttpServletRequest(), response, "r");
        ctx.setApiName(api);
        ctx.setAppId(appId);
        ctx.setClientIp("127.0.0.1");
        ctx.setApiDefinition(new ApiDefinition(api));
        return ctx;
    }

    @Test
    public void rateLimitRejects429WithHeaders() {
        GatewaySettings settings = new GatewaySettings();
        LimitConfig defaults = new LimitConfig();
        defaults.setQps(1L);
        defaults.setBurst(1L);
        settings.setDefaults(defaults);
        SettingsHolder holder = new SettingsHolder(settings);
        AccessLimitHandler handler = new AccessLimitHandler(new LocalRateLimiter(), new LocalQuotaCounter(), holder);

        MockHttpServletResponse okResp = new MockHttpServletResponse();
        GatewayContext first = context("api.a", null, okResp);
        assertTrue(handler.preHandle(first));
        assertEquals("1", okResp.getHeader("X-RateLimit-Limit"));
        assertEquals("0", okResp.getHeader("X-RateLimit-Remaining"));

        MockHttpServletResponse rejectedResp = new MockHttpServletResponse();
        GatewayContext second = context("api.a", null, rejectedResp);
        assertFalse(handler.preHandle(second));
        assertEquals(ErrorCode.RATE_LIMITED, second.getErrorCode());
        assertEquals(429, second.getErrorCode().getHttpStatus());
        assertNotNull(rejectedResp.getHeader("Retry-After"));
        assertEquals("1", rejectedResp.getHeader("X-RateLimit-Limit"));
    }

    @Test
    public void quotaRejectsAfterDailyLimit() {
        GatewaySettings settings = new GatewaySettings();
        ApiRuleConfig rule = new ApiRuleConfig("api.q");
        LimitConfig limits = new LimitConfig();
        limits.setDailyQuota(2L);
        rule.getLimits().mergeFrom(limits);
        settings.getApiRules().put("api.q", rule);
        SettingsHolder holder = new SettingsHolder(settings);
        final AtomicLong now = new AtomicLong(1_700_000_000_000L);
        AccessLimitHandler handler = new AccessLimitHandler(new LocalRateLimiter(), new LocalQuotaCounter(),
                holder, now::get, ZoneId.of("UTC"));

        MockHttpServletResponse r1 = new MockHttpServletResponse();
        assertTrue(handler.preHandle(context("api.q", null, r1)));
        assertEquals("2", r1.getHeader("X-Quota-Limit"));
        assertEquals("1", r1.getHeader("X-Quota-Remaining"));
        assertTrue(handler.preHandle(context("api.q", null, new MockHttpServletResponse())));

        MockHttpServletResponse r3 = new MockHttpServletResponse();
        GatewayContext third = context("api.q", null, r3);
        assertFalse(handler.preHandle(third));
        assertEquals(ErrorCode.QUOTA_EXCEEDED, third.getErrorCode());
        assertEquals(429, third.getErrorCode().getHttpStatus());
        assertEquals("0", r3.getHeader("X-Quota-Remaining"));
    }

    @Test
    public void whitelistedAppSkipsRateAndQuota() {
        GatewaySettings settings = new GatewaySettings();
        ApiRuleConfig rule = new ApiRuleConfig("api.w");
        LimitConfig limits = new LimitConfig();
        limits.setDailyQuota(1L);
        limits.setQps(1L);
        limits.setBurst(1L);
        rule.getLimits().mergeFrom(limits);
        settings.getApiRules().put("api.w", rule);
        settings.setWhitelistApps(new LinkedHashSet<String>(Arrays.asList("vip")));
        SettingsHolder holder = new SettingsHolder(settings);
        AccessLimitHandler handler = new AccessLimitHandler(new LocalRateLimiter(), new LocalQuotaCounter(), holder);
        for (int i = 0; i < 5; i++) {
            assertTrue(handler.preHandle(context("api.w", "vip", new MockHttpServletResponse())));
        }
    }

    @Test
    public void concurrencyHandlerRejectsAndReleaseHandlerFreesPermit() {
        GatewaySettings settings = new GatewaySettings();
        LimitConfig defaults = new LimitConfig();
        defaults.setMaxConcurrency(1);
        settings.setDefaults(defaults);
        SettingsHolder holder = new SettingsHolder(settings);
        ConcurrencyLimitHandler handler = new ConcurrencyLimitHandler(new LocalConcurrencyLimiter(), holder);
        ConcurrencyReleaseHandler release = new ConcurrencyReleaseHandler();

        GatewayContext first = context("api.c", null, new MockHttpServletResponse());
        assertTrue(handler.preHandle(first));
        assertNotNull(first.getAttribute(ConcurrencyLimitHandler.ATTR_PERMIT));

        GatewayContext second = context("api.c", null, new MockHttpServletResponse());
        assertFalse(handler.preHandle(second));
        assertEquals(ErrorCode.CONCURRENCY_LIMIT, second.getErrorCode());
        assertEquals(429, second.getErrorCode().getHttpStatus());

        release.afterHandle(first, null);
        assertNull(first.getAttribute(ConcurrencyLimitHandler.ATTR_PERMIT));
        GatewayContext third = context("api.c", null, new MockHttpServletResponse());
        assertTrue(handler.preHandle(third));
        release.afterHandle(third, null);
    }

    @Test
    public void appAndAppApiOverridesApply() {
        GatewaySettings settings = new GatewaySettings();
        LimitConfig defaults = new LimitConfig();
        defaults.setQps(100L);
        defaults.setDailyQuota(1000L);
        settings.setDefaults(defaults);
        ApiRuleConfig apiRule = new ApiRuleConfig("api.x");
        LimitConfig apiLimits = new LimitConfig();
        apiLimits.setQps(10L);
        apiRule.getLimits().mergeFrom(apiLimits);
        settings.getApiRules().put("api.x", apiRule);
        LimitConfig appLimits = new LimitConfig();
        appLimits.setMonthlyQuota(50L);
        settings.getAppRules().put("app1", appLimits);
        LimitConfig appApiLimits = new LimitConfig();
        appApiLimits.setDailyQuota(5L);
        java.util.Map<String, LimitConfig> byApi = new java.util.LinkedHashMap<String, LimitConfig>();
        byApi.put("api.x", appApiLimits);
        settings.getAppApiRules().put("app1", byApi);

        ApiDefinition def = new ApiDefinition("api.x");
        LimitConfig effective = settings.resolveLimits(def, "app1");
        assertEquals(Long.valueOf(10L), effective.getQps());
        assertEquals(Long.valueOf(50L), effective.getMonthlyQuota());
        assertEquals(Long.valueOf(5L), effective.getDailyQuota());
        assertEquals(Long.valueOf(1000L), settings.resolveLimits(def, "app2").getDailyQuota());
    }
}
