package org.hrf.gateway.core.handler;

import org.hrf.BeforeHandler;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.LimitConfig;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.RequestOutcome;
import org.hrf.gateway.spi.ConcurrencyLimiter;
import org.hrf.gateway.spi.ConcurrencyPermit;

/**
 * Acquires a concurrency permit before invocation. The permit is always
 * released by {@link ConcurrencyReleaseHandler} in the post-handler chain.
 */
public class ConcurrencyLimitHandler implements BeforeHandler {

    public static final int ORDER = 40;
    public static final String ATTR_PERMIT = "gateway.concurrency.permit";

    private final ConcurrencyLimiter limiter;
    private final SettingsHolder settingsHolder;

    public ConcurrencyLimitHandler(ConcurrencyLimiter limiter, SettingsHolder settingsHolder) {
        this.limiter = limiter;
        this.settingsHolder = settingsHolder;
    }

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public boolean preHandle(GatewayContext ctx) {
        ApiDefinition definition = ctx.getApiDefinition();
        if (definition == null) {
            return true;
        }
        GatewaySettings settings = settingsHolder.get();
        LimitConfig limits = settings.resolveLimits(definition, ctx.getAppId());
        Integer max = limits.getMaxConcurrency();
        if (max == null) {
            max = definition.getMaxConcurrency();
        }
        if (max == null || max <= 0) {
            return true;
        }
        long waitTimeout = limits.getWaitTimeoutMs() == null ? definition.getWaitTimeoutMs() : limits.getWaitTimeoutMs();
        String key = LimitKeys.scopeKey(settings, definition, ctx.getAppId());
        ConcurrencyPermit permit = limiter.tryAcquire(key, max, waitTimeout);
        if (permit == null) {
            ctx.setOutcome(RequestOutcome.CONCURRENCY_REJECTED);
            return ctx.reject(ErrorCode.CONCURRENCY_LIMIT, "concurrency limit exceeded");
        }
        ctx.setAttribute(ATTR_PERMIT, permit);
        return true;
    }
}
