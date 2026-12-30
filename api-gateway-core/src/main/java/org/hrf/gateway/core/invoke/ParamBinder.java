package org.hrf.gateway.core.invoke;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.GatewayException;
import org.hrf.gateway.model.ParamDefinition;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.util.Map;

/**
 * Binds the JSON params map on {@link GatewayContext} to the Java method
 * parameters of a local @MappingApi target. Servlet request/response and
 * GatewayContext parameters are injected automatically.
 */
public class ParamBinder {

    private final Gson gson;

    public ParamBinder(Gson gson) {
        this.gson = gson == null ? new Gson() : gson;
    }

    public Object[] bind(ApiDefinition definition, GatewayContext ctx) {
        Method method = definition.getTargetMethod();
        if (method == null) {
            throw new GatewayException(ErrorCode.SERVICE_UNAVAILABLE, "api has no local target method");
        }
        Class<?>[] types = method.getParameterTypes();
        Type[] genericTypes = method.getGenericParameterTypes();
        Object[] args = new Object[types.length];
        Map<String, Object> params = ctx.getParams();
        for (ParamDefinition param : definition.getParams()) {
            int index = param.getIndex();
            if (index < 0 || index >= args.length) {
                continue;
            }
            Class<?> type = types[index];
            if (type.isAssignableFrom(HttpServletRequest.class)) {
                args[index] = ctx.getRequest();
                continue;
            }
            if (type.isAssignableFrom(HttpServletResponse.class)) {
                args[index] = ctx.getResponse();
                continue;
            }
            if (type.isAssignableFrom(GatewayContext.class)) {
                args[index] = ctx;
                continue;
            }
            String name = param.getName();
            Object raw = params == null ? null : params.get(name);
            if (raw == null) {
                args[index] = primitiveDefault(type);
                continue;
            }
            if (type == Object.class) {
                args[index] = raw;
            } else if (type == String.class) {
                args[index] = raw instanceof String ? raw : stringify(raw);
            } else if (type.isInstance(raw)) {
                args[index] = raw;
            } else {
                try {
                    String json = gson.toJson(raw);
                    Type targetType = genericTypes.length == types.length ? genericTypes[index] : type;
                    args[index] = gson.fromJson(json, targetType);
                } catch (Exception e) {
                    throw new GatewayException(ErrorCode.PARAM_ERROR,
                            "invalid parameter '" + name + "' for type " + type.getSimpleName());
                }
            }
        }
        return args;
    }

    private String stringify(Object raw) {
        if (raw instanceof String) {
            return (String) raw;
        }
        if (raw instanceof Map || raw instanceof Iterable || raw.getClass().isArray()) {
            return gson.toJson(raw);
        }
        return String.valueOf(raw);
    }

    private Object primitiveDefault(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == char.class) {
            return Character.valueOf('\0');
        }
        if (type == byte.class) {
            return Byte.valueOf((byte) 0);
        }
        if (type == short.class) {
            return Short.valueOf((short) 0);
        }
        if (type == int.class) {
            return Integer.valueOf(0);
        }
        if (type == long.class) {
            return Long.valueOf(0L);
        }
        if (type == float.class) {
            return Float.valueOf(0F);
        }
        if (type == double.class) {
            return Double.valueOf(0D);
        }
        return null;
    }
}
