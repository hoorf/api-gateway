package org.hrf.gateway.core.handler;

import org.hrf.ParameterCheck;
import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.ParamRule;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Validates required flags, JSON types and lightweight schema constraints
 * (length, numeric range, regex, allowed values) for declared parameters.
 */
public class DefaultParameterCheck implements ParameterCheck {

    public static final int ORDER = 50;

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public boolean preHandle(GatewayContext ctx) {
        if (ctx.getParamsParseError() != null) {
            ctx.setOutcome(org.hrf.gateway.model.RequestOutcome.PARAM_ERROR);
            return ctx.reject(ErrorCode.PARAM_ERROR, "invalid params: " + ctx.getParamsParseError());
        }
        ApiDefinition definition = ctx.getApiDefinition();
        if (definition == null || definition.getParamRules().isEmpty()) {
            return true;
        }
        Map<String, Object> params = ctx.getParams();
        for (Map.Entry<String, ParamRule> entry : definition.getParamRules().entrySet()) {
            String name = entry.getKey();
            ParamRule rule = entry.getValue();
            Object value = params.get(name);
            boolean missing = value == null || (value instanceof String && ((String) value).isEmpty());
            if (missing) {
                if (rule.isRequired()) {
                    ctx.setOutcome(org.hrf.gateway.model.RequestOutcome.PARAM_ERROR);
                    return ctx.reject(ErrorCode.PARAM_ERROR, "parameter '" + name + "' is required");
                }
                continue;
            }
            String error = validate(name, value, rule);
            if (error != null) {
                ctx.setOutcome(org.hrf.gateway.model.RequestOutcome.PARAM_ERROR);
                return ctx.reject(ErrorCode.PARAM_ERROR, error);
            }
        }
        return true;
    }

    private String validate(String name, Object value, ParamRule rule) {
        if (rule.getType() != null && !rule.getType().isEmpty() && !typeMatches(rule.getType(), value)) {
            return "parameter '" + name + "' must be of type " + rule.getType();
        }
        if (value instanceof String) {
            String str = (String) value;
            if (rule.getMinLength() != null && str.length() < rule.getMinLength()) {
                return "parameter '" + name + "' is shorter than " + rule.getMinLength();
            }
            if (rule.getMaxLength() != null && str.length() > rule.getMaxLength()) {
                return "parameter '" + name + "' is longer than " + rule.getMaxLength();
            }
            if (rule.getPattern() != null && !rule.getPattern().isEmpty()
                    && !Pattern.compile(rule.getPattern()).matcher(str).matches()) {
                return "parameter '" + name + "' does not match pattern";
            }
        }
        if (rule.getMin() != null || rule.getMax() != null) {
            Double number = asDouble(value);
            if (number == null) {
                return "parameter '" + name + "' must be numeric";
            }
            if (rule.getMin() != null && number < rule.getMin()) {
                return "parameter '" + name + "' is less than " + rule.getMin();
            }
            if (rule.getMax() != null && number > rule.getMax()) {
                return "parameter '" + name + "' is greater than " + rule.getMax();
            }
        }
        if (rule.getAllowedValues() != null && !rule.getAllowedValues().isEmpty()
                && !rule.getAllowedValues().contains(stringValue(value))) {
            return "parameter '" + name + "' has a value that is not allowed";
        }
        return null;
    }

    private boolean typeMatches(String type, Object value) {
        String t = type.toLowerCase();
        if ("string".equals(t)) {
            return value instanceof String;
        } else if ("integer".equals(t) || "int".equals(t) || "long".equals(t)) {
            Double d = asDouble(value);
            return d != null && d == Math.rint(d);
        } else if ("number".equals(t) || "double".equals(t) || "float".equals(t)) {
            return value instanceof Number || asDouble(value) != null;
        } else if ("boolean".equals(t) || "bool".equals(t)) {
            return value instanceof Boolean || "true".equalsIgnoreCase(String.valueOf(value))
                    || "false".equalsIgnoreCase(String.valueOf(value));
        } else if ("object".equals(t)) {
            return value instanceof Map;
        } else if ("array".equals(t) || "list".equals(t)) {
            return value instanceof List;
        }
        return true;
    }

    private Double asDouble(Object value) {
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (Exception e) {
            return null;
        }
    }

    private String stringValue(Object value) {
        if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            if (d == Math.rint(d) && !Double.isInfinite(d)) {
                return String.valueOf((long) d);
            }
        }
        return String.valueOf(value);
    }
}
