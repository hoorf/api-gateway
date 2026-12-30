package org.hrf.gateway.core.handler;

import org.hrf.BlackListCheck;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;

import java.util.Set;

/**
 * Rejects requests whose client IP or X-App-Id is present in the configured
 * blacklist (supporting {@code *} as a wildcard).
 */
public class DefaultBlackListCheck implements BlackListCheck {

    public static final int ORDER = 10;

    private final SettingsHolder settingsHolder;

    public DefaultBlackListCheck(SettingsHolder settingsHolder) {
        this.settingsHolder = settingsHolder;
    }

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public boolean preHandle(GatewayContext ctx) {
        GatewaySettings settings = settingsHolder.get();
        String ip = ctx.getClientIp();
        if (ip != null && matches(settings.getBlacklistIps(), ip)) {
            ctx.setOutcome(org.hrf.gateway.model.RequestOutcome.FORBIDDEN);
            return ctx.reject(ErrorCode.FORBIDDEN, "ip is blacklisted");
        }
        String appId = ctx.getAppId();
        if (appId == null) {
            appId = ctx.getRequest().getHeader("X-App-Id");
        }
        if (appId != null && matches(settings.getBlacklistApps(), appId)) {
            ctx.setOutcome(org.hrf.gateway.model.RequestOutcome.FORBIDDEN);
            return ctx.reject(ErrorCode.FORBIDDEN, "app is blacklisted");
        }
        return true;
    }

    private static boolean matches(Set<String> blacklist, String value) {
        return blacklist != null && (blacklist.contains(value) || blacklist.contains("*"));
    }
}
