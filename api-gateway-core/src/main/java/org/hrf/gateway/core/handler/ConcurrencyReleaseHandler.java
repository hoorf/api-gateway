package org.hrf.gateway.core.handler;

import org.hrf.AfterHandler;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.spi.ConcurrencyPermit;

/**
 * Releases the concurrency permit acquired by {@link ConcurrencyLimitHandler}.
 * Runs before metrics recording so in-flight counts are accurate.
 */
public class ConcurrencyReleaseHandler implements AfterHandler {

    public static final int ORDER = 10;

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public void afterHandle(GatewayContext ctx, Throwable ex) {
        Object value = ctx.getAttribute(ConcurrencyLimitHandler.ATTR_PERMIT);
        if (value instanceof ConcurrencyPermit) {
            ctx.setAttribute(ConcurrencyLimitHandler.ATTR_PERMIT, null);
            try {
                ((ConcurrencyPermit) value).release();
            } catch (Exception ignored) {
                // release must never break the response path
            }
        }
    }
}
