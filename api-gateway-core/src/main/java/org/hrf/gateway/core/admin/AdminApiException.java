package org.hrf.gateway.core.admin;

/** Business exception with HTTP status/code mapping for the admin API. */
public class AdminApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int httpStatus;
    private final String code;

    public AdminApiException(int httpStatus, String message) {
        this(httpStatus, String.valueOf(httpStatus), message, null);
    }

    public AdminApiException(int httpStatus, String code, String message) {
        this(httpStatus, code, message, null);
    }

    public AdminApiException(int httpStatus, String code, String message, Throwable cause) {
        super(message, cause);
        this.httpStatus = httpStatus;
        this.code = code == null ? String.valueOf(httpStatus) : code;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public String getCode() {
        return code;
    }

    @Override
    public String toString() {
        return "AdminApiException{httpStatus=" + httpStatus + ", code='" + code + "', message='" + getMessage() + "'}";
    }
}
