package org.hrf;

import org.hrf.gateway.model.GatewayContext;

/**
 * Post-invocation handler, guaranteed to run in a finally block. Handlers are
 * executed in ascending {@link #order()} order.
 */
public interface AfterHandler {

    int order();

    void afterHandle(GatewayContext ctx, Throwable ex);
}
