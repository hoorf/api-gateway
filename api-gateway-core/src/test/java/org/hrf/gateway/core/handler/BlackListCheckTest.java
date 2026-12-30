package org.hrf.gateway.core.handler;

import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Arrays;
import java.util.LinkedHashSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BlackListCheckTest {

    private GatewaySettings settings(String... ipOrApp) {
        GatewaySettings settings = new GatewaySettings();
        settings.setBlacklistIps(new LinkedHashSet<String>(Arrays.asList("10.0.0.9")));
        settings.setBlacklistApps(new LinkedHashSet<String>(Arrays.asList("bad-app")));
        return settings;
    }

    private GatewayContext context(String ip, String appHeader) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.addHeader("X-App-Id", appHeader);
        GatewayContext ctx = new GatewayContext(req, new MockHttpServletResponse(), "r");
        ctx.setClientIp(ip);
        ctx.setApiDefinition(new ApiDefinition("api"));
        return ctx;
    }

    @Test
    public void blocksBlacklistedIp() {
        DefaultBlackListCheck check = new DefaultBlackListCheck(new SettingsHolder(settings()));
        GatewayContext ctx = context("10.0.0.9", "good-app");
        assertFalse(check.preHandle(ctx));
        assertEquals(ErrorCode.FORBIDDEN, ctx.getErrorCode());
    }

    @Test
    public void blocksBlacklistedApp() {
        DefaultBlackListCheck check = new DefaultBlackListCheck(new SettingsHolder(settings()));
        GatewayContext ctx = context("10.0.0.1", "bad-app");
        assertFalse(check.preHandle(ctx));
        assertEquals(ErrorCode.FORBIDDEN, ctx.getErrorCode());
    }

    @Test
    public void allowsNormalRequest() {
        DefaultBlackListCheck check = new DefaultBlackListCheck(new SettingsHolder(settings()));
        assertTrue(check.preHandle(context("10.0.0.1", "good-app")));
    }

    @Test
    public void wildcardBlocksAll() {
        GatewaySettings settings = settings();
        settings.setBlacklistIps(new LinkedHashSet<String>(Arrays.asList("*")));
        DefaultBlackListCheck check = new DefaultBlackListCheck(new SettingsHolder(settings));
        assertFalse(check.preHandle(context("10.0.0.1", "good-app")));
    }
}
