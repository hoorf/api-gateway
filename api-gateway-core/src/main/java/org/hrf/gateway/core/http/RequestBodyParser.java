package org.hrf.gateway.core.http;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.GatewayException;

import javax.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Prepares the gateway context from either a JSON request body (POST/PUT/etc.)
 * or the legacy query/form parameters. In JSON mode the body is the single
 * source of truth for {@code method} and {@code params}.
 */
public class RequestBodyParser {

    private final SettingsHolder settingsHolder;
    private final long fixedMaxBodyBytes;
    private final Gson gson;

    public RequestBodyParser(SettingsHolder settingsHolder, Gson gson) {
        this.settingsHolder = settingsHolder;
        this.fixedMaxBodyBytes = -1L;
        this.gson = gson == null ? new Gson() : gson;
    }

    /** Fixed-limit constructor for compatibility and tests without a SettingsHolder. */
    public RequestBodyParser(long maxBodyBytes, Gson gson) {
        this.settingsHolder = null;
        this.fixedMaxBodyBytes = maxBodyBytes;
        this.gson = gson == null ? new Gson() : gson;
    }

    public void prepare(GatewayContext ctx) {
        HttpServletRequest request = ctx.getRequest();
        String contentType = request.getContentType();
        String mediaType = null;
        boolean json = false;
        boolean form = false;
        boolean charsetSupported = true;
        if (contentType != null && !contentType.trim().isEmpty()) {
            String[] parts = contentType.split(";");
            mediaType = parts[0].trim().toLowerCase(Locale.ROOT);
            json = "application/json".equals(mediaType) || mediaType.endsWith("+json");
            form = "application/x-www-form-urlencoded".equals(mediaType) || "multipart/form-data".equals(mediaType);
            for (int i = 1; i < parts.length; i++) {
                String param = parts[i].trim();
                int eq = param.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String name = param.substring(0, eq).trim();
                if ("charset".equalsIgnoreCase(name)) {
                    String value = param.substring(eq + 1).trim();
                    if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                        value = value.substring(1, value.length() - 1).trim();
                    }
                    if (!"utf-8".equalsIgnoreCase(value)) {
                        charsetSupported = false;
                    }
                }
            }
        }
        if (json) {
            if (!charsetSupported) {
                throw new GatewayException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                        "unsupported charset; only UTF-8 is supported");
            }
            prepareJson(ctx, request);
            return;
        }
        if (mediaType != null && !form) {
            if (hasBody(request)) {
                throw new GatewayException(ErrorCode.UNSUPPORTED_MEDIA_TYPE,
                        "unsupported content type: " + mediaType);
            }
        }
        prepareLegacy(ctx, request);
    }

    private void prepareJson(GatewayContext ctx, HttpServletRequest request) {
        long maxBytes = settingsHolder == null ? fixedMaxBodyBytes : settingsHolder.get().getMaxBodyBytes();
        String rawBody = HttpBodyReader.readUtf8(request, maxBytes);
        if (rawBody == null || rawBody.trim().isEmpty()) {
            throw new GatewayException(ErrorCode.PARAM_ERROR, "request body must not be empty");
        }
        JsonElement root;
        try {
            root = new JsonParser().parse(rawBody);
        } catch (Exception e) {
            throw new GatewayException(ErrorCode.PARAM_ERROR, "malformed JSON request body");
        }
        if (root == null || !root.isJsonObject()) {
            throw new GatewayException(ErrorCode.PARAM_ERROR, "request body must be a JSON object");
        }
        JsonObject object = root.getAsJsonObject();
        JsonElement methodElement = object.get("method");
        if (methodElement == null || !methodElement.isJsonPrimitive()
                || !((JsonPrimitive) methodElement).isString()) {
            throw new GatewayException(ErrorCode.PARAM_ERROR, "method must be a non-empty string");
        }
        String method = methodElement.getAsString();
        if (method == null || method.trim().isEmpty()) {
            throw new GatewayException(ErrorCode.PARAM_ERROR, "method must be a non-empty string");
        }
        Map<String, Object> parsedParams = new LinkedHashMap<String, Object>();
        JsonElement paramsElement = object.get("params");
        if (paramsElement != null && !paramsElement.isJsonNull()) {
            if (!paramsElement.isJsonObject()) {
                throw new GatewayException(ErrorCode.PARAM_ERROR, "params must be a JSON object");
            }
            try {
                Map<?, ?> parsed = gson.fromJson(paramsElement, Map.class);
                if (parsed != null) {
                    for (Map.Entry<?, ?> entry : parsed.entrySet()) {
                        parsedParams.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                }
            } catch (Exception e) {
                throw new GatewayException(ErrorCode.PARAM_ERROR, "malformed JSON request body");
            }
        }
        ctx.setJsonBody(true);
        ctx.setRawBody(rawBody);
        ctx.setRawParams(null);
        ctx.setApiName(method);
        ctx.setParams(parsedParams);
        ctx.setParamsParsed(true);
        ctx.setParamsParseError(null);
    }

    private void prepareLegacy(GatewayContext ctx, HttpServletRequest request) {
        String apiName = request.getParameter("method");
        ctx.setApiName(apiName);
        String rawParams = request.getParameter("params");
        ctx.setRawParams(rawParams);
        ctx.setRawBody(null);
        ctx.setJsonBody(false);
        if (rawParams == null || rawParams.trim().isEmpty()) {
            ctx.getParams().clear();
            ctx.setParamsParsed(true);
            return;
        }
        try {
            JsonElement element = new JsonParser().parse(rawParams);
            if (element == null || !element.isJsonObject()) {
                ctx.setParamsParseError("params must be a JSON object");
                return;
            }
            Map<?, ?> parsed = gson.fromJson(element, Map.class);
            if (parsed != null) {
                Map<String, Object> params = new LinkedHashMap<String, Object>();
                for (Map.Entry<?, ?> entry : parsed.entrySet()) {
                    params.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                ctx.setParams(params);
            }
            ctx.setParamsParsed(true);
        } catch (Exception e) {
            ctx.setParamsParseError(e.getMessage() == null ? "malformed JSON" : e.getMessage());
        }
    }

    private static boolean hasBody(HttpServletRequest request) {
        if (request.getContentLengthLong() > 0L) {
            return true;
        }
        String transferEncoding = request.getHeader("Transfer-Encoding");
        if (transferEncoding != null) {
            for (String part : transferEncoding.split(",")) {
                if ("chunked".equalsIgnoreCase(part.trim())) {
                    return true;
                }
            }
        }
        return false;
    }
}
