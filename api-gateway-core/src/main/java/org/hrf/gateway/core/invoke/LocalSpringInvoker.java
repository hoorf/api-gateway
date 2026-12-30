package org.hrf.gateway.core.invoke;

import com.google.gson.Gson;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.GatewayException;
import org.hrf.gateway.spi.Invoker;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Default invoker: reflectively invokes a local Spring bean method discovered
 * from {@code @MappingApi}.
 */
public class LocalSpringInvoker implements Invoker {

    private final ParamBinder paramBinder;

    public LocalSpringInvoker() {
        this(new Gson());
    }

    public LocalSpringInvoker(Gson gson) {
        this.paramBinder = new ParamBinder(gson);
    }

    public LocalSpringInvoker(ParamBinder paramBinder) {
        this.paramBinder = paramBinder;
    }

    @Override
    public Object invoke(ApiDefinition definition, GatewayContext context) throws Exception {
        Object target = definition.getTargetObject();
        Method method = definition.getTargetMethod();
        if (target == null || method == null) {
            throw new GatewayException(ErrorCode.SERVICE_UNAVAILABLE, "local target not found for api " + definition.getApiName());
        }
        Object[] args = paramBinder.bind(definition, context);
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof GatewayException) {
                throw (GatewayException) cause;
            }
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw new RuntimeException(cause);
        }
    }
}
