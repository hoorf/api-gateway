package org.hrf.gateway.core.config;

import org.hrf.gateway.model.AuthMode;
import org.hrf.gateway.model.InvokeType;
import org.hrf.gateway.model.ParamRule;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-API rule read from {@code gateway.apis.<apiName>.*}.
 */
public class ApiRuleConfig {

    private String apiName;
    private AuthMode authMode;
    private final LimitConfig limits = new LimitConfig();
    private final Map<String, ParamRule> paramRules = new LinkedHashMap<String, ParamRule>();
    private InvokeType invokeType;
    private final List<String> remoteUrls = new ArrayList<String>();
    private String remoteMethod;
    private Integer remoteRetries;
    private Long remoteConnectTimeoutMs;
    private Long remoteReadTimeoutMs;
    private Integer circuitBreakerFailures;
    private Long circuitBreakerResetMs;

    public ApiRuleConfig(String apiName) {
        this.apiName = apiName;
    }

    public String getApiName() {
        return apiName;
    }

    public AuthMode getAuthMode() {
        return authMode;
    }

    public void setAuthMode(AuthMode authMode) {
        this.authMode = authMode;
    }

    public LimitConfig getLimits() {
        return limits;
    }

    public Map<String, ParamRule> getParamRules() {
        return paramRules;
    }

    public InvokeType getInvokeType() {
        return invokeType;
    }

    public void setInvokeType(InvokeType invokeType) {
        this.invokeType = invokeType;
    }

    public List<String> getRemoteUrls() {
        return remoteUrls;
    }

    public String getRemoteMethod() {
        return remoteMethod;
    }

    public void setRemoteMethod(String remoteMethod) {
        this.remoteMethod = remoteMethod;
    }

    public Integer getRemoteRetries() {
        return remoteRetries;
    }

    public void setRemoteRetries(Integer remoteRetries) {
        this.remoteRetries = remoteRetries;
    }

    public Long getRemoteConnectTimeoutMs() {
        return remoteConnectTimeoutMs;
    }

    public void setRemoteConnectTimeoutMs(Long remoteConnectTimeoutMs) {
        this.remoteConnectTimeoutMs = remoteConnectTimeoutMs;
    }

    public Long getRemoteReadTimeoutMs() {
        return remoteReadTimeoutMs;
    }

    public void setRemoteReadTimeoutMs(Long remoteReadTimeoutMs) {
        this.remoteReadTimeoutMs = remoteReadTimeoutMs;
    }

    public Integer getCircuitBreakerFailures() {
        return circuitBreakerFailures;
    }

    public void setCircuitBreakerFailures(Integer circuitBreakerFailures) {
        this.circuitBreakerFailures = circuitBreakerFailures;
    }

    public Long getCircuitBreakerResetMs() {
        return circuitBreakerResetMs;
    }

    public void setCircuitBreakerResetMs(Long circuitBreakerResetMs) {
        this.circuitBreakerResetMs = circuitBreakerResetMs;
    }
}
