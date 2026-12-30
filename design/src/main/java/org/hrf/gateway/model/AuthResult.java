package org.hrf.gateway.model;

/**
 * Result of an {@link org.hrf.Authentication} check.
 */
public class AuthResult {

    private final boolean success;
    private final String appId;
    private final ErrorCode errorCode;
    private final String message;

    private AuthResult(boolean success, String appId, ErrorCode errorCode, String message) {
        this.success = success;
        this.appId = appId;
        this.errorCode = errorCode;
        this.message = message;
    }

    public static AuthResult success(String appId) {
        return new AuthResult(true, appId, null, null);
    }

    public static AuthResult failure(ErrorCode errorCode, String message) {
        return new AuthResult(false, null, errorCode, message);
    }

    public boolean isSuccess() {
        return success;
    }

    public String getAppId() {
        return appId;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public String getMessage() {
        return message;
    }
}
