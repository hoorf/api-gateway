package org.hrf;

import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.GatewayException;
import org.hrf.gateway.registry.ApiRegistry;

/**
 * Resolves the requested API name ({@code method} request parameter) to an
 * immutable {@link ApiDefinition}. Missing APIs raise a 404 business error.
 */
public class Router {

    private final ApiRegistry registry;

    public Router(ApiRegistry registry) {
        this.registry = registry;
    }

    public ApiDefinition route(GatewayContext ctx) {
        String apiName = ctx.getApiName();
        if (apiName == null || apiName.trim().isEmpty()) {
            throw new GatewayException(ErrorCode.API_NOT_FOUND);
        }
        ApiDefinition definition = registry.get(apiName);
        if (definition == null) {
            throw new GatewayException(ErrorCode.API_NOT_FOUND);
        }
        ctx.setApiDefinition(definition);
        return definition;
    }

    public ApiRegistry getRegistry() {
        return registry;
    }
}
