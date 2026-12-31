package org.hrf.gateway.model;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-request gateway context flowing through the whole pipeline.
 */
public class GatewayContext {

    private final HttpServletRequest request;
    private final HttpServletResponse response;
    private final String requestId;
    private final long startTimeMillis;
    private final long startTimeNanos;
    private final Map<String, Object> attributes = new ConcurrentHashMap<String, Object>();

    private ApiDefinition apiDefinition;
    private String apiName;
    private String rawParams;
    private String rawBody;
    private boolean jsonBody;
    private Map<String, Object> params = new LinkedHashMap<String, Object>();
    private boolean paramsParsed;
    private String paramsParseError;
    private String appId;
    private String clientIp;
    private Object result;
    private Throwable exception;
    private ErrorCode errorCode;
    private String errorMessage;
    private RequestOutcome outcome;
    private long elapsedMs;

    public GatewayContext(HttpServletRequest request, HttpServletResponse response, String requestId) {
        this.request = request;
        this.response = response;
        this.requestId = requestId;
        this.startTimeMillis = System.currentTimeMillis();
        this.startTimeNanos = System.nanoTime();
    }

    /**
     * Rejects the request with the given error and returns {@code false} so a
     * pre-handler can simply {@code return ctx.reject(...)}.
     */
    public boolean reject(ErrorCode code, String message) {
        this.errorCode = code == null ? ErrorCode.INTERNAL_ERROR : code;
        this.errorMessage = message == null ? this.errorCode.getDefaultMessage() : message;
        this.outcome = outcomeFor(this.errorCode);
        return false;
    }

    public static RequestOutcome outcomeFor(ErrorCode code) {
        if (code == null || code == ErrorCode.SUCCESS) {
            return RequestOutcome.SUCCESS;
        }
        switch (code) {
            case UNAUTHORIZED:
                return RequestOutcome.AUTH_FAILED;
            case FORBIDDEN:
                return RequestOutcome.FORBIDDEN;
            case API_NOT_FOUND:
                return RequestOutcome.API_NOT_FOUND;
            case PARAM_ERROR:
            case PAYLOAD_TOO_LARGE:
            case UNSUPPORTED_MEDIA_TYPE:
                return RequestOutcome.PARAM_ERROR;
            case RATE_LIMITED:
                return RequestOutcome.RATE_LIMITED;
            case QUOTA_EXCEEDED:
                return RequestOutcome.QUOTA_EXCEEDED;
            case CONCURRENCY_LIMIT:
                return RequestOutcome.CONCURRENCY_REJECTED;
            default:
                return RequestOutcome.SYSTEM_ERROR;
        }
    }

    public boolean isFailed() {
        return errorCode != null && errorCode != ErrorCode.SUCCESS;
    }

    public HttpServletRequest getRequest() {
        return request;
    }

    public HttpServletResponse getResponse() {
        return response;
    }

    public String getRequestId() {
        return requestId;
    }

    public long getStartTimeMillis() {
        return startTimeMillis;
    }

    public long getStartTimeNanos() {
        return startTimeNanos;
    }

    public ApiDefinition getApiDefinition() {
        return apiDefinition;
    }

    public void setApiDefinition(ApiDefinition apiDefinition) {
        this.apiDefinition = apiDefinition;
    }

    public String getApiName() {
        return apiName;
    }

    public void setApiName(String apiName) {
        this.apiName = apiName;
    }

    public String getRawParams() {
        return rawParams;
    }

    public void setRawParams(String rawParams) {
        this.rawParams = rawParams;
    }

    public String getRawBody() {
        return rawBody;
    }

    public void setRawBody(String rawBody) {
        this.rawBody = rawBody;
    }

    public boolean isJsonBody() {
        return jsonBody;
    }

    public void setJsonBody(boolean jsonBody) {
        this.jsonBody = jsonBody;
    }

    public Map<String, Object> getParams() {
        return params;
    }

    public void setParams(Map<String, Object> params) {
        this.params = params == null ? new LinkedHashMap<String, Object>() : params;
    }

    public boolean isParamsParsed() {
        return paramsParsed;
    }

    public void setParamsParsed(boolean paramsParsed) {
        this.paramsParsed = paramsParsed;
    }

    public String getParamsParseError() {
        return paramsParseError;
    }

    public void setParamsParseError(String paramsParseError) {
        this.paramsParseError = paramsParseError;
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId;
    }

    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    public Object getResult() {
        return result;
    }

    public void setResult(Object result) {
        this.result = result;
    }

    public Throwable getException() {
        return exception;
    }

    public void setException(Throwable exception) {
        this.exception = exception;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(ErrorCode errorCode) {
        this.errorCode = errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public RequestOutcome getOutcome() {
        return outcome;
    }

    public void setOutcome(RequestOutcome outcome) {
        this.outcome = outcome;
    }

    public long getElapsedMs() {
        return elapsedMs;
    }

    public void setElapsedMs(long elapsedMs) {
        this.elapsedMs = elapsedMs;
    }

    public Map<String, Object> getAttributes() {
        return attributes;
    }

    public Object getAttribute(String key) {
        return attributes.get(key);
    }

    public void setAttribute(String key, Object value) {
        if (value == null) {
            attributes.remove(key);
        } else {
            attributes.put(key, value);
        }
    }
}
