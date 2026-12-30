package org.hrf.gateway.core.handler;

import org.hrf.AccessLimit;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.LimitConfig;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.RequestOutcome;
import org.hrf.gateway.spi.QuotaCounter;
import org.hrf.gateway.spi.QuotaResult;
import org.hrf.gateway.spi.RateLimitResult;
import org.hrf.gateway.spi.RateLimiter;

import javax.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.function.LongSupplier;

/**
 * Applies QPS token bucket and daily/monthly quota rules. Sets standard
 * X-RateLimit-* / X-Quota-* / Retry-After headers and rejects with HTTP 429.
 */
public class AccessLimitHandler implements AccessLimit {

    public static final int ORDER = 30;

    private final RateLimiter rateLimiter;
    private final QuotaCounter quotaCounter;
    private final SettingsHolder settingsHolder;
    private final LongSupplier clockMillis;
    private final ZoneId zoneId;

    public AccessLimitHandler(RateLimiter rateLimiter, QuotaCounter quotaCounter, SettingsHolder settingsHolder) {
        this(rateLimiter, quotaCounter, settingsHolder, new LongSupplier() {
            @Override
            public long getAsLong() {
                return System.currentTimeMillis();
            }
        }, ZoneId.systemDefault());
    }

    public AccessLimitHandler(RateLimiter rateLimiter, QuotaCounter quotaCounter, SettingsHolder settingsHolder,
                              LongSupplier clockMillis, ZoneId zoneId) {
        this.rateLimiter = rateLimiter;
        this.quotaCounter = quotaCounter;
        this.settingsHolder = settingsHolder;
        this.clockMillis = clockMillis;
        this.zoneId = zoneId;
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
        if (settings.isWhitelisted(ctx.getAppId(), ctx.getClientIp())) {
            return true;
        }
        LimitConfig limits = settings.resolveLimits(definition, ctx.getAppId());
        String scope = LimitKeys.scopeKey(settings, definition, ctx.getAppId());

        Long qps = limits.getQps();
        if (qps != null && qps > 0L) {
            long burst = limits.getBurst() != null && limits.getBurst() > 0L ? limits.getBurst() : qps;
            RateLimitResult result = rateLimiter.tryAcquire(scope, qps, burst);
            HttpServletResponse response = ctx.getResponse();
            if (response != null) {
                response.setHeader("X-RateLimit-Limit", String.valueOf(result.getLimit()));
                response.setHeader("X-RateLimit-Remaining", String.valueOf(result.getRemaining()));
                response.setHeader("X-RateLimit-Reset", String.valueOf(result.getResetSeconds()));
            }
            if (!result.isAllowed()) {
                if (response != null) {
                    response.setHeader("Retry-After", String.valueOf(Math.max(1L, result.getRetryAfterSeconds())));
                }
                ctx.setOutcome(RequestOutcome.RATE_LIMITED);
                return ctx.reject(ErrorCode.RATE_LIMITED, null);
            }
        }

        long nowMillis = clockMillis.getAsLong();
        LocalDateTime now = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zoneId);
        HttpServletResponse response = ctx.getResponse();

        Long daily = limits.getDailyQuota();
        if (daily != null && daily > 0L) {
            String key = "daily:" + GatewaySettings.dailyKeySuffix(now.toLocalDate()) + ":" + scope;
            long ttl = GatewaySettings.secondsUntilEndOfDay(now);
            QuotaResult result = quotaCounter.tryConsume(key, daily, ttl);
            if (response != null) {
                response.setHeader("X-Quota-Limit", String.valueOf(result.getLimit()));
                response.setHeader("X-Quota-Remaining", String.valueOf(result.getRemaining()));
                response.setHeader("X-Quota-Reset", String.valueOf(result.getResetSeconds()));
            }
            if (!result.isAllowed()) {
                ctx.setOutcome(RequestOutcome.QUOTA_EXCEEDED);
                return ctx.reject(ErrorCode.QUOTA_EXCEEDED, null);
            }
        }

        Long monthly = limits.getMonthlyQuota();
        if (monthly != null && monthly > 0L) {
            String key = "monthly:" + GatewaySettings.monthlyKeySuffix(now.toLocalDate()) + ":" + scope;
            long ttl = GatewaySettings.secondsUntilEndOfMonth(now);
            QuotaResult result = quotaCounter.tryConsume(key, monthly, ttl);
            if (response != null) {
                response.setHeader("X-Quota-Limit", String.valueOf(result.getLimit()));
                response.setHeader("X-Quota-Remaining", String.valueOf(result.getRemaining()));
                response.setHeader("X-Quota-Reset", String.valueOf(result.getResetSeconds()));
            }
            if (!result.isAllowed()) {
                ctx.setOutcome(RequestOutcome.QUOTA_EXCEEDED);
                return ctx.reject(ErrorCode.QUOTA_EXCEEDED, null);
            }
        }
        return true;
    }
}
