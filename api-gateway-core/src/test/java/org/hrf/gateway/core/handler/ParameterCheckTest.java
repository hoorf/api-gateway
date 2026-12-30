package org.hrf.gateway.core.handler;

import org.hrf.gateway.model.ApiDefinition;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.ParamRule;
import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ParameterCheckTest {

    private final DefaultParameterCheck check = new DefaultParameterCheck();

    private GatewayContext context(String api, Map<String, Object> params) {
        GatewayContext ctx = new GatewayContext(new MockHttpServletRequest(), new MockHttpServletResponse(), "r");
        ctx.setApiName(api);
        ctx.setParams(params);
        ApiDefinition def = new ApiDefinition(api);
        ctx.setApiDefinition(def);
        return ctx;
    }

    @Test
    public void requiredParameterMissingRejected() {
        GatewayContext ctx = context("api", new LinkedHashMap<String, Object>());
        ctx.getApiDefinition().getParamRules().put("id", new ParamRule().setRequired(true));
        assertFalse(check.preHandle(ctx));
        assertEquals(ErrorCode.PARAM_ERROR, ctx.getErrorCode());
        assertTrue(ctx.getErrorMessage().contains("id"));
    }

    @Test
    public void typeAndSchemaValidation() {
        GatewayContext ctx = context("api", new LinkedHashMap<String, Object>());
        ParamRule rule = new ParamRule().setRequired(true).setType("integer").setMin(1.0).setMax(10.0);
        ctx.getApiDefinition().getParamRules().put("age", rule);

        ctx.getParams().put("age", "abc");
        assertFalse(check.preHandle(ctx));
        assertEquals(ErrorCode.PARAM_ERROR, ctx.getErrorCode());

        ctx.getParams().put("age", 12);
        assertFalse(check.preHandle(ctx));

        ctx.getParams().put("age", 5);
        assertTrue(check.preHandle(ctx));
    }

    @Test
    public void stringPatternLengthAndAllowedValues() {
        GatewayContext ctx = context("api", new LinkedHashMap<String, Object>());
        ParamRule rule = new ParamRule().setType("string").setMinLength(2).setMaxLength(4)
                .setPattern("[a-z]+").setAllowedValues(new LinkedHashSet<String>(Arrays.asList("ab", "cd")));
        ctx.getApiDefinition().getParamRules().put("code", rule);

        ctx.getParams().put("code", "a");
        assertFalse(check.preHandle(ctx));
        ctx.getParams().put("code", "ABC");
        assertFalse(check.preHandle(ctx));
        ctx.getParams().put("code", "ab");
        assertTrue(check.preHandle(ctx));
        ctx.getParams().put("code", "zz");
        assertFalse(check.preHandle(ctx));
    }

    @Test
    public void malformedParamsJsonRejected() {
        GatewayContext ctx = context("api", new LinkedHashMap<String, Object>());
        ctx.setParamsParseError("bad json");
        assertFalse(check.preHandle(ctx));
        assertEquals(ErrorCode.PARAM_ERROR, ctx.getErrorCode());
    }
}
