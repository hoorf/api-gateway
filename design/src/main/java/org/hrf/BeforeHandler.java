package org.hrf;

import org.hrf.gateway.model.GatewayContext;

/**
 * Pre-invocation handler. Handlers are executed in ascending {@link #order()}
 * order. Returning {@code false} (or setting an error on the context) short
 * circuits the remaining pre-handlers and the API invocation.
 */
public interface BeforeHandler {

    int order();

    boolean preHandle(GatewayContext ctx);
}
