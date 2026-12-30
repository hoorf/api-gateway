package org.hrf.gateway.model;

/**
 * One completed request record used for metrics aggregation and access logs.
 */
public class AccessRecord {

    private long timestamp;
    private String requestId;
    private String appId;
    private String apiName;
    private String clientIp;
    private long elapsedMs;
    private RequestOutcome outcome;
    private int statusCode;
    private String errorMessage;

    public AccessRecord() {
    }

    public AccessRecord(long timestamp, String requestId, String appId, String apiName, String clientIp,
                        long elapsedMs, RequestOutcome outcome, int statusCode, String errorMessage) {
        this.timestamp = timestamp;
        this.requestId = requestId;
        this.appId = appId;
        this.apiName = apiName;
        this.clientIp = clientIp;
        this.elapsedMs = elapsedMs;
        this.outcome = outcome;
        this.statusCode = statusCode;
        this.errorMessage = errorMessage;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId;
    }

    public String getApiName() {
        return apiName;
    }

    public void setApiName(String apiName) {
        this.apiName = apiName;
    }

    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    public long getElapsedMs() {
        return elapsedMs;
    }

    public void setElapsedMs(long elapsedMs) {
        this.elapsedMs = elapsedMs;
    }

    public RequestOutcome getOutcome() {
        return outcome;
    }

    public void setOutcome(RequestOutcome outcome) {
        this.outcome = outcome;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public void setStatusCode(int statusCode) {
        this.statusCode = statusCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }
}
