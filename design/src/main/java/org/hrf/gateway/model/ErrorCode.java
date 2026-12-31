package org.hrf.gateway.model;

/**
 * Unified business error codes with aligned HTTP status codes.
 */
public enum ErrorCode {

    SUCCESS("200", 200, "ok"),
    PARAM_ERROR("400", 400, "PARAM_ERROR"),
    PAYLOAD_TOO_LARGE("413", 413, "PAYLOAD_TOO_LARGE"),
    UNSUPPORTED_MEDIA_TYPE("415", 415, "UNSUPPORTED_MEDIA_TYPE"),
    UNAUTHORIZED("401", 401, "UNAUTHORIZED"),
    FORBIDDEN("403", 403, "FORBIDDEN"),
    API_NOT_FOUND("404", 404, "API_NOT_FOUND"),
    METHOD_NOT_ALLOWED("405", 405, "METHOD_NOT_ALLOWED"),
    RATE_LIMITED("429", 429, "RATE_LIMITED"),
    QUOTA_EXCEEDED("429", 429, "QUOTA_EXCEEDED"),
    CONCURRENCY_LIMIT("429", 429, "CONCURRENCY_LIMIT"),
    INTERNAL_ERROR("500", 500, "INTERNAL_ERROR"),
    SERVICE_UNAVAILABLE("503", 503, "SERVICE_UNAVAILABLE");

    private final String code;
    private final int httpStatus;
    private final String defaultMessage;

    ErrorCode(String code, int httpStatus, String defaultMessage) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.defaultMessage = defaultMessage;
    }

    public String getCode() {
        return code;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
