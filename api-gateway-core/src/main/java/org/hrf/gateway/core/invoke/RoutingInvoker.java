package org.hrf.gateway.core.invoke;

import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.GatewayException;
import org.hrf.gateway.model.InvokeType;
import org.hrf.gateway.spi.Invoker;

import java.util.EnumMap;
import java.util.Map;

/**
 * Dispatches to the invoker matching {@link ApiDefinition#getInvokeType()}.
 */
public class RoutingInvoker implements Invoker {

    private final Map<InvokeType, Invoker> invokers = new EnumMap<InvokeType, Invoker>(InvokeType.class);

    public RoutingInvoker(Invoker localInvoker, Invoker remoteInvoker) {
        if (localInvoker != null) {
            invokers.put(InvokeType.LOCAL, localInvoker);
        }
        if (remoteInvoker != null) {
            invokers.put(InvokeType.REMOTE_HTTP, remoteInvoker);
        }
    }

    public RoutingInvoker register(InvokeType type, Invoker invoker) {
        if (type != null && invoker != null) {
            invokers.put(type, invoker);
        }
        return this;
    }

    @Override
    public Object invoke(ApiDefinition definition, GatewayContext context) throws Exception {
        Invoker invoker = invokers.get(definition.getInvokeType());
        if (invoker == null) {
            throw new GatewayException(ErrorCode.SERVICE_UNAVAILABLE,
                    "no invoker registered for type " + definition.getInvokeType());
        }
        return invoker.invoke(definition, context);
    }
}
