package org.hrf;

import org.hrf.gateway.model.GatewayContext;

/**
 * Top-level gateway pipeline handler. It routes the request, runs the
 * pre-handler chain, invokes the target API and runs the post-handler chain.
 */
public interface MainHandler {

    void handle(GatewayContext ctx);
}
