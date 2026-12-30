package org.hrf.gateway.model;

/**
 * Unified gateway response payload:
 * {@code {"code":"200","message":"ok","data":{...},"requestId":"..."}}.
 */
public class GatewayResponse {

    private String code;
    private String message;
    private Object data;
    private String requestId;

    public GatewayResponse() {
    }

    public GatewayResponse(String code, String message, Object data, String requestId) {
        this.code = code;
        this.message = message;
        this.data = data;
        this.requestId = requestId;
    }

    public static GatewayResponse success(Object data, String requestId) {
        return new GatewayResponse(ErrorCode.SUCCESS.getCode(), ErrorCode.SUCCESS.getDefaultMessage(), data, requestId);
    }

    public static GatewayResponse error(ErrorCode errorCode, String message, String requestId) {
        return new GatewayResponse(errorCode.getCode(),
                message == null ? errorCode.getDefaultMessage() : message, null, requestId);
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public Object getData() {
        return data;
    }

    public void setData(Object data) {
        this.data = data;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }
}
