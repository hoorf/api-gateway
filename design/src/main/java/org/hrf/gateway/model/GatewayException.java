package org.hrf.gateway.model;

/**
 * Business exception carrying an {@link ErrorCode}. Handlers and invokers can
 * throw it to produce a unified error response.
 */
public class GatewayException extends RuntimeException {

    private final ErrorCode errorCode;

    public GatewayException(ErrorCode errorCode) {
        this(errorCode, errorCode.getDefaultMessage());
    }

    public GatewayException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public GatewayException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
