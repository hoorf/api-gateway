package org.hrf.gateway.core.handler;

import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.LimitConfig;
import org.hrf.gateway.model.ApiDefinition;

/**
 * Builds limiter bucket keys following the rule dimensions
 * (global defaults -> per app -> per api -> app+api; nearest overrides).
 */
final class LimitKeys {

    private LimitKeys() {
    }

    static String scopeKey(GatewaySettings settings, ApiDefinition definition, String appId) {
        String apiName = definition.getApiName();
        if (appId != null) {
            LimitConfig appApi = settings.appApiRule(appId, apiName);
            if (hasAnyLimit(appApi)) {
                return "app-api:" + appId + ":" + apiName;
            }
            LimitConfig app = settings.appRule(appId);
            if (hasAnyLimit(app)) {
                return "app:" + appId;
            }
        }
        return "api:" + apiName;
    }

    private static boolean hasAnyLimit(LimitConfig limits) {
        return limits != null && (limits.getQps() != null || limits.getBurst() != null
                || limits.getDailyQuota() != null || limits.getMonthlyQuota() != null
                || limits.getMaxConcurrency() != null);
    }
}
