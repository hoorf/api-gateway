package org.hrf.gateway.model;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable-by-convention description of one gateway API: target method (or
 * remote address plus merged config rules). New instances are built during
 * registry scanning and are not mutated afterwards.
 */
public class ApiDefinition {

    private final String apiName;
    private Object targetObject;
    private Method targetMethod;
    private List<ParamDefinition> params = new ArrayList<ParamDefinition>();
    private Map<String, ParamRule> paramRules = new LinkedHashMap<String, ParamRule>();

    private AuthMode authMode = AuthMode.NONE;
    /** Authentication was explicitly configured for this API (required/optional/none). */
    private boolean authExplicit;
    private Long qps;
    private Long burst;
    private Long dailyQuota;
    private Long monthlyQuota;
    private Integer maxConcurrency;
    private String concurrencyKey = "api";
    private long timeoutMs = 3000L;
    private long waitTimeoutMs = 0L;

    private InvokeType invokeType = InvokeType.LOCAL;
    private List<String> remoteUrls = new ArrayList<String>();
    private String remoteMethod = "POST";
    private int remoteRetries = 0;
    private long remoteConnectTimeoutMs = 1000L;
    private long remoteReadTimeoutMs = 3000L;
    private int circuitBreakerFailures = 5;
    private long circuitBreakerResetMs = 10000L;

    public ApiDefinition(String apiName) {
        this.apiName = apiName;
    }

    public String getApiName() {
        return apiName;
    }

    public Object getTargetObject() {
        return targetObject;
    }

    public ApiDefinition setTargetObject(Object targetObject) {
        this.targetObject = targetObject;
        return this;
    }

    public Method getTargetMethod() {
        return targetMethod;
    }

    public ApiDefinition setTargetMethod(Method targetMethod) {
        this.targetMethod = targetMethod;
        return this;
    }

    public List<ParamDefinition> getParams() {
        return params;
    }

    public ApiDefinition setParams(List<ParamDefinition> params) {
        this.params = params == null ? new ArrayList<ParamDefinition>() : params;
        return this;
    }

    public Map<String, ParamRule> getParamRules() {
        return paramRules;
    }

    public ApiDefinition setParamRules(Map<String, ParamRule> paramRules) {
        this.paramRules = paramRules == null ? new LinkedHashMap<String, ParamRule>() : paramRules;
        return this;
    }

    public ParamRule getParamRule(String name) {
        return paramRules.get(name);
    }

    public AuthMode getAuthMode() {
        return authMode;
    }

    public ApiDefinition setAuthMode(AuthMode authMode) {
        this.authMode = authMode == null ? AuthMode.NONE : authMode;
        return this;
    }

    public boolean isAuthExplicit() {
        return authExplicit;
    }

    public ApiDefinition setAuthExplicit(boolean authExplicit) {
        this.authExplicit = authExplicit;
        return this;
    }

    public Long getQps() {
        return qps;
    }

    public ApiDefinition setQps(Long qps) {
        this.qps = qps;
        return this;
    }

    public Long getBurst() {
        return burst;
    }

    public ApiDefinition setBurst(Long burst) {
        this.burst = burst;
        return this;
    }

    public Long getDailyQuota() {
        return dailyQuota;
    }

    public ApiDefinition setDailyQuota(Long dailyQuota) {
        this.dailyQuota = dailyQuota;
        return this;
    }

    public Long getMonthlyQuota() {
        return monthlyQuota;
    }

    public ApiDefinition setMonthlyQuota(Long monthlyQuota) {
        this.monthlyQuota = monthlyQuota;
        return this;
    }

    public Integer getMaxConcurrency() {
        return maxConcurrency;
    }

    public ApiDefinition setMaxConcurrency(Integer maxConcurrency) {
        this.maxConcurrency = maxConcurrency;
        return this;
    }

    public String getConcurrencyKey() {
        return concurrencyKey;
    }

    public ApiDefinition setConcurrencyKey(String concurrencyKey) {
        this.concurrencyKey = concurrencyKey;
        return this;
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }

    public ApiDefinition setTimeoutMs(long timeoutMs) {
        this.timeoutMs = timeoutMs;
        return this;
    }

    public long getWaitTimeoutMs() {
        return waitTimeoutMs;
    }

    public ApiDefinition setWaitTimeoutMs(long waitTimeoutMs) {
        this.waitTimeoutMs = waitTimeoutMs;
        return this;
    }

    public InvokeType getInvokeType() {
        return invokeType;
    }

    public ApiDefinition setInvokeType(InvokeType invokeType) {
        this.invokeType = invokeType == null ? InvokeType.LOCAL : invokeType;
        return this;
    }

    public List<String> getRemoteUrls() {
        return remoteUrls;
    }

    public ApiDefinition setRemoteUrls(List<String> remoteUrls) {
        this.remoteUrls = remoteUrls == null ? new ArrayList<String>() : remoteUrls;
        return this;
    }

    public String getRemoteMethod() {
        return remoteMethod;
    }

    public ApiDefinition setRemoteMethod(String remoteMethod) {
        this.remoteMethod = remoteMethod;
        return this;
    }

    public int getRemoteRetries() {
        return remoteRetries;
    }

    public ApiDefinition setRemoteRetries(int remoteRetries) {
        this.remoteRetries = remoteRetries;
        return this;
    }

    public long getRemoteConnectTimeoutMs() {
        return remoteConnectTimeoutMs;
    }

    public ApiDefinition setRemoteConnectTimeoutMs(long remoteConnectTimeoutMs) {
        this.remoteConnectTimeoutMs = remoteConnectTimeoutMs;
        return this;
    }

    public long getRemoteReadTimeoutMs() {
        return remoteReadTimeoutMs;
    }

    public ApiDefinition setRemoteReadTimeoutMs(long remoteReadTimeoutMs) {
        this.remoteReadTimeoutMs = remoteReadTimeoutMs;
        return this;
    }

    public int getCircuitBreakerFailures() {
        return circuitBreakerFailures;
    }

    public ApiDefinition setCircuitBreakerFailures(int circuitBreakerFailures) {
        this.circuitBreakerFailures = circuitBreakerFailures;
        return this;
    }

    public long getCircuitBreakerResetMs() {
        return circuitBreakerResetMs;
    }

    public ApiDefinition setCircuitBreakerResetMs(long circuitBreakerResetMs) {
        this.circuitBreakerResetMs = circuitBreakerResetMs;
        return this;
    }
}
