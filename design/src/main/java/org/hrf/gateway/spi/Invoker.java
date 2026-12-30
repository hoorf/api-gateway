package org.hrf.gateway.spi;

import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.GatewayContext;

/**
 * Invokes the actual target API. Local Spring beans and remote HTTP services
 * are both pluggable through this extension point.
 */
public interface Invoker {

    Object invoke(ApiDefinition definition, GatewayContext context) throws Exception;
}
