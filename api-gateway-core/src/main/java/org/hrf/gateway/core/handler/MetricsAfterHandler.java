package org.hrf.gateway.core.handler;

import org.hrf.AfterHandler;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.spi.MetricsCollector;

/**
 * Records metrics and access logs after concurrency permits are released.
 */
public class MetricsAfterHandler implements AfterHandler {

    public static final int ORDER = 20;

    private final MetricsCollector metricsCollector;

    public MetricsAfterHandler(MetricsCollector metricsCollector) {
        this.metricsCollector = metricsCollector;
    }

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public void afterHandle(GatewayContext ctx, Throwable ex) {
        try {
            metricsCollector.requestCompleted(AccessRecords.from(ctx));
        } catch (Exception ignored) {
            // monitoring must never break the request path
        }
    }
}
