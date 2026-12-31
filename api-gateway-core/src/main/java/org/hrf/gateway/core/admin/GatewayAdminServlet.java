package org.hrf.gateway.core.admin;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.hrf.gateway.core.config.AdminSettings;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.core.http.HttpBodyReader;
import org.hrf.gateway.model.AccessRecord;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayException;
import org.hrf.gateway.model.GatewayResponse;
import org.hrf.gateway.model.MetricsSnapshot;
import org.hrf.gateway.spi.MetricsCollector;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Built-in monitoring admin endpoint: serves a self-contained static page and
 * JSON APIs ({@code /api/overview}, {@code /api/metrics}, {@code /api/logs},
 * {@code /api/reload}, {@code /api/credentials*}) protected by an independent
 * admin token and IP allowlist.
 */
public class GatewayAdminServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private static final String HEADER_TOKEN = "X-Admin-Token";
    private static final Logger LOG = Logger.getLogger(GatewayAdminServlet.class.getName());

    private static final int ROUTE_COLLECTION = 1;
    private static final int ROUTE_ITEM = 2;
    private static final int ROUTE_ROTATE = 3;

    private final SettingsHolder settingsHolder;
    private final MetricsCollector metricsCollector;
    private final Runnable refreshAction;
    private final CredentialAdminService credentialAdminService;
    private final Gson gson = new GsonBuilder().serializeNulls().create();

    public GatewayAdminServlet(SettingsHolder settingsHolder, MetricsCollector metricsCollector,
                               Runnable refreshAction) {
        this(settingsHolder, metricsCollector, refreshAction, null);
    }

    public GatewayAdminServlet(SettingsHolder settingsHolder, MetricsCollector metricsCollector,
                               Runnable refreshAction, CredentialAdminService credentialAdminService) {
        this.settingsHolder = settingsHolder;
        this.metricsCollector = metricsCollector;
        this.refreshAction = refreshAction;
        this.credentialAdminService = credentialAdminService;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        GatewaySettings settings = settingsHolder.get();
        AdminSettings admin = settings.getAdmin();
        if (!admin.isEnabled()) {
            writeError(resp, 404, "NOT_FOUND", "admin is disabled");
            return;
        }
        String path = normalizePath(req.getPathInfo());
        if ("/".equals(path) || "/index.html".equals(path)) {
            writeHtml(resp, loadPage());
            return;
        }
        if (!authorize(req, resp, admin)) {
            return;
        }
        CredentialRoute credentialRoute = credentialRoute(path);
        if (credentialRoute != null) {
            if (credentialAdminService == null) {
                writeError(resp, 501, "NOT_IMPLEMENTED", "credential admin not enabled");
                return;
            }
            handleCredentialGet(req, resp, credentialRoute);
            return;
        }
        if ("/api/overview".equals(path) || "/api/metrics".equals(path)) {
            int window = intParam(req, "window", 60, 1, 300);
            MetricsSnapshot snapshot = metricsCollector.snapshot(window);
            writeSuccess(resp, snapshot);
        } else if ("/api/logs".equals(path)) {
            int limit = intParam(req, "limit", 100, 1, 1000);
            List<AccessRecord> logs = metricsCollector.recentLogs(limit);
            writeSuccess(resp, logs);
        } else {
            writeError(resp, 404, "NOT_FOUND", "unknown admin path: " + path);
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        GatewaySettings settings = settingsHolder.get();
        AdminSettings admin = settings.getAdmin();
        if (!admin.isEnabled()) {
            writeError(resp, 404, "NOT_FOUND", "admin is disabled");
            return;
        }
        if (!authorize(req, resp, admin)) {
            return;
        }
        String path = normalizePath(req.getPathInfo());
        CredentialRoute credentialRoute = credentialRoute(path);
        if (credentialRoute != null) {
            if (credentialAdminService == null) {
                writeError(resp, 501, "NOT_IMPLEMENTED", "credential admin not enabled");
                return;
            }
            if (credentialRoute.type == ROUTE_COLLECTION) {
                handleCredentialCreate(req, resp);
            } else if (credentialRoute.type == ROUTE_ROTATE) {
                handleCredentialRotate(req, resp, credentialRoute);
            } else {
                methodNotAllowed(resp, "GET, PUT, DELETE");
            }
            return;
        }
        if ("/api/reload".equals(path)) {
            try {
                if (refreshAction != null) {
                    refreshAction.run();
                }
                Map<String, Object> data = new LinkedHashMap<String, Object>();
                data.put("refreshed", true);
                writeSuccess(resp, data);
            } catch (Exception e) {
                writeError(resp, 500, "RELOAD_FAILED", e.getMessage() == null ? "reload failed" : e.getMessage());
            }
        } else {
            writeError(resp, 404, "NOT_FOUND", "unknown admin path: " + path);
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        GatewaySettings settings = settingsHolder.get();
        AdminSettings admin = settings.getAdmin();
        if (!admin.isEnabled()) {
            writeError(resp, 404, "NOT_FOUND", "admin is disabled");
            return;
        }
        if (!authorize(req, resp, admin)) {
            return;
        }
        String path = normalizePath(req.getPathInfo());
        CredentialRoute credentialRoute = credentialRoute(path);
        if (credentialRoute == null) {
            writeError(resp, 404, "NOT_FOUND", "unknown admin path: " + path);
            return;
        }
        if (credentialAdminService == null) {
            writeError(resp, 501, "NOT_IMPLEMENTED", "credential admin not enabled");
            return;
        }
        if (credentialRoute.type == ROUTE_ITEM) {
            handleCredentialUpdate(req, resp, credentialRoute);
        } else if (credentialRoute.type == ROUTE_COLLECTION) {
            methodNotAllowed(resp, "GET, POST");
        } else {
            methodNotAllowed(resp, "POST");
        }
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        GatewaySettings settings = settingsHolder.get();
        AdminSettings admin = settings.getAdmin();
        if (!admin.isEnabled()) {
            writeError(resp, 404, "NOT_FOUND", "admin is disabled");
            return;
        }
        if (!authorize(req, resp, admin)) {
            return;
        }
        String path = normalizePath(req.getPathInfo());
        CredentialRoute credentialRoute = credentialRoute(path);
        if (credentialRoute == null) {
            writeError(resp, 404, "NOT_FOUND", "unknown admin path: " + path);
            return;
        }
        if (credentialAdminService == null) {
            writeError(resp, 501, "NOT_IMPLEMENTED", "credential admin not enabled");
            return;
        }
        if (credentialRoute.type == ROUTE_ITEM) {
            handleCredentialDelete(req, resp, credentialRoute);
        } else if (credentialRoute.type == ROUTE_COLLECTION) {
            methodNotAllowed(resp, "GET, POST");
        } else {
            methodNotAllowed(resp, "POST");
        }
    }

    private void handleCredentialGet(HttpServletRequest req, HttpServletResponse resp,
                                     CredentialRoute route) throws IOException {
        try {
            if (route.type == ROUTE_COLLECTION) {
                boolean includeRevoked = Boolean.parseBoolean(req.getParameter("includeRevoked"));
                writeSuccess(resp, credentialAdminService.list(includeRevoked));
            } else if (route.type == ROUTE_ITEM) {
                String appId = decodeAppId(route.rawAppId);
                writeSuccess(resp, credentialAdminService.detail(appId));
            } else {
                methodNotAllowed(resp, "POST");
            }
        } catch (AdminApiException e) {
            writeError(resp, e.getHttpStatus(), e.getCode(), e.getMessage());
        } catch (RuntimeException e) {
            LOG.warning("Credential admin GET failed: " + e.getClass().getSimpleName());
            writeError(resp, 500, "500", "internal error");
        }
    }

    private void handleCredentialCreate(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String remoteIp = req.getRemoteAddr();
        JsonObject body;
        try {
            String raw = readAdminBody(req);
            if (raw.trim().isEmpty()) {
                throw new AdminApiException(400, "request body must not be empty");
            }
            body = parseJsonObject(raw);
        } catch (AdminApiException e) {
            credentialAdminService.auditRejected("CREATE", null, remoteIp, e.getMessage());
            writeError(resp, e.getHttpStatus(), e.getCode(), e.getMessage());
            return;
        } catch (RuntimeException e) {
            LOG.warning("Credential admin CREATE request failed: " + e.getClass().getSimpleName());
            credentialAdminService.auditRejected("CREATE", null, remoteIp, "internal error");
            writeError(resp, 500, "500", "internal error");
            return;
        }
        try {
            writeSuccess(resp, credentialAdminService.create(body, remoteIp));
        } catch (AdminApiException e) {
            writeError(resp, e.getHttpStatus(), e.getCode(), e.getMessage());
        } catch (RuntimeException e) {
            LOG.warning("Credential admin CREATE failed: " + e.getClass().getSimpleName());
            writeError(resp, 500, "500", "internal error");
        }
    }

    private void handleCredentialUpdate(HttpServletRequest req, HttpServletResponse resp,
                                        CredentialRoute route) throws IOException {
        String remoteIp = req.getRemoteAddr();
        String appId;
        try {
            appId = decodeAppId(route.rawAppId);
        } catch (AdminApiException e) {
            credentialAdminService.auditRejected("UPDATE", null, remoteIp, e.getMessage());
            writeError(resp, e.getHttpStatus(), e.getCode(), e.getMessage());
            return;
        }
        JsonObject body;
        try {
            String raw = readAdminBody(req);
            if (raw.trim().isEmpty()) {
                throw new AdminApiException(400, "request body must not be empty");
            }
            body = parseJsonObject(raw);
        } catch (AdminApiException e) {
            credentialAdminService.auditRejected("UPDATE", appId, remoteIp, e.getMessage());
            writeError(resp, e.getHttpStatus(), e.getCode(), e.getMessage());
            return;
        } catch (RuntimeException e) {
            LOG.warning("Credential admin UPDATE request failed: " + e.getClass().getSimpleName());
            credentialAdminService.auditRejected("UPDATE", appId, remoteIp, "internal error");
            writeError(resp, 500, "500", "internal error");
            return;
        }
        try {
            writeSuccess(resp, credentialAdminService.update(appId, body, remoteIp));
        } catch (AdminApiException e) {
            writeError(resp, e.getHttpStatus(), e.getCode(), e.getMessage());
        } catch (RuntimeException e) {
            LOG.warning("Credential admin UPDATE failed: " + e.getClass().getSimpleName());
            writeError(resp, 500, "500", "internal error");
        }
    }

    private void handleCredentialRotate(HttpServletRequest req, HttpServletResponse resp,
                                        CredentialRoute route) throws IOException {
        String remoteIp = req.getRemoteAddr();
        String appId;
        try {
            appId = decodeAppId(route.rawAppId);
        } catch (AdminApiException e) {
            credentialAdminService.auditRejected("ROTATE", null, remoteIp, e.getMessage());
            writeError(resp, e.getHttpStatus(), e.getCode(), e.getMessage());
            return;
        }
        JsonObject body = null;
        try {
            String raw = readAdminBody(req);
            if (!raw.trim().isEmpty()) {
                body = parseJsonObject(raw);
            }
        } catch (AdminApiException e) {
            credentialAdminService.auditRejected("ROTATE", appId, remoteIp, e.getMessage());
            writeError(resp, e.getHttpStatus(), e.getCode(), e.getMessage());
            return;
        } catch (RuntimeException e) {
            LOG.warning("Credential admin ROTATE request failed: " + e.getClass().getSimpleName());
            credentialAdminService.auditRejected("ROTATE", appId, remoteIp, "internal error");
            writeError(resp, 500, "500", "internal error");
            return;
        }
        try {
            writeSuccess(resp, credentialAdminService.rotate(appId, body, remoteIp));
        } catch (AdminApiException e) {
            writeError(resp, e.getHttpStatus(), e.getCode(), e.getMessage());
        } catch (RuntimeException e) {
            LOG.warning("Credential admin ROTATE failed: " + e.getClass().getSimpleName());
            writeError(resp, 500, "500", "internal error");
        }
    }

    private void handleCredentialDelete(HttpServletRequest req, HttpServletResponse resp,
                                        CredentialRoute route) throws IOException {
        String remoteIp = req.getRemoteAddr();
        String appId;
        try {
            appId = decodeAppId(route.rawAppId);
        } catch (AdminApiException e) {
            credentialAdminService.auditRejected("REVOKE", null, remoteIp, e.getMessage());
            writeError(resp, e.getHttpStatus(), e.getCode(), e.getMessage());
            return;
        }
        try {
            writeSuccess(resp, credentialAdminService.revoke(appId, remoteIp));
        } catch (AdminApiException e) {
            writeError(resp, e.getHttpStatus(), e.getCode(), e.getMessage());
        } catch (RuntimeException e) {
            LOG.warning("Credential admin REVOKE failed: " + e.getClass().getSimpleName());
            writeError(resp, 500, "500", "internal error");
        }
    }

    private void methodNotAllowed(HttpServletResponse resp, String allow) throws IOException {
        resp.setHeader("Allow", allow);
        writeError(resp, 405, "405", "method not allowed");
    }

    private String readAdminBody(HttpServletRequest req) throws AdminApiException {
        long maxBytes = settingsHolder.get().getMaxBodyBytes();
        String contentType = req.getContentType();
        if (hasBody(req) && !isJsonUtf8(contentType)) {
            throw new AdminApiException(415, "unsupported media type; Content-Type must be application/json and UTF-8");
        }
        String raw;
        try {
            raw = HttpBodyReader.readUtf8(req, maxBytes);
        } catch (GatewayException e) {
            int status = e.getErrorCode() == ErrorCode.PAYLOAD_TOO_LARGE ? 413 : 400;
            String message = e.getMessage() == null ? "failed to read request body" : e.getMessage();
            throw new AdminApiException(status, message);
        }
        if (raw != null && !raw.trim().isEmpty() && !isJsonUtf8(contentType)) {
            throw new AdminApiException(415, "unsupported media type; Content-Type must be application/json and UTF-8");
        }
        return raw == null ? "" : raw;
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

    private static boolean isJsonUtf8(String contentType) {
        if (contentType == null || contentType.trim().isEmpty()) {
            return false;
        }
        String[] parts = contentType.split(";");
        String mediaType = parts[0].trim().toLowerCase(Locale.ROOT);
        if (!"application/json".equals(mediaType) && !mediaType.endsWith("+json")) {
            return false;
        }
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
                    return false;
                }
            }
        }
        return true;
    }

    private static JsonObject parseJsonObject(String raw) {
        JsonElement root;
        try {
            root = new JsonParser().parse(raw);
        } catch (RuntimeException e) {
            throw new AdminApiException(400, "malformed JSON request body");
        }
        if (root == null || !root.isJsonObject()) {
            throw new AdminApiException(400, "request body must be a JSON object");
        }
        return root.getAsJsonObject();
    }

    private static String decodeAppId(String rawAppId) {
        try {
            return URLDecoder.decode(rawAppId, "UTF-8");
        } catch (Exception e) {
            throw new AdminApiException(400, "invalid appId");
        }
    }

    private static CredentialRoute credentialRoute(String path) {
        if ("/api/credentials".equals(path)) {
            return new CredentialRoute(ROUTE_COLLECTION, null);
        }
        String prefix = "/api/credentials/";
        if (!path.startsWith(prefix)) {
            return null;
        }
        String rest = path.substring(prefix.length());
        if (rest.isEmpty()) {
            return null;
        }
        String[] parts = rest.split("/", -1);
        if (parts.length == 1 && !parts[0].isEmpty()) {
            return new CredentialRoute(ROUTE_ITEM, parts[0]);
        }
        if (parts.length == 2 && !parts[0].isEmpty() && "rotate".equals(parts[1])) {
            return new CredentialRoute(ROUTE_ROTATE, parts[0]);
        }
        return null;
    }

    private boolean authorize(HttpServletRequest req, HttpServletResponse resp, AdminSettings admin) throws IOException {
        String remoteIp = req.getRemoteAddr();
        if (!ipAllowed(remoteIp, admin.getIpAllowlist())) {
            writeError(resp, 403, ErrorCode.FORBIDDEN.getDefaultMessage(), "ip is not allowed");
            return false;
        }
        String expected = admin.getToken();
        if (expected == null || expected.isEmpty()) {
            writeError(resp, 401, ErrorCode.UNAUTHORIZED.getDefaultMessage(), "admin token is not configured");
            return false;
        }
        String provided = req.getHeader(HEADER_TOKEN);
        if (provided == null || provided.isEmpty()) {
            provided = req.getParameter("token");
        }
        if (provided == null || !constantTimeEquals(expected, provided)) {
            writeError(resp, 401, ErrorCode.UNAUTHORIZED.getDefaultMessage(), "invalid admin token");
            return false;
        }
        return true;
    }

    static boolean ipAllowed(String remoteIp, java.util.Set<String> allowlist) {
        if (allowlist == null || allowlist.isEmpty() || allowlist.contains("*")) {
            return true;
        }
        if (remoteIp == null) {
            return false;
        }
        String normalized = normalizeIp(remoteIp);
        for (String entry : allowlist) {
            if (entry == null || entry.trim().isEmpty()) {
                continue;
            }
            String allowed = entry.trim();
            if ("*".equals(allowed) || normalizeIp(allowed).equals(normalized)) {
                return true;
            }
            if (allowed.contains("/") && cidrMatches(normalized, allowed)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeIp(String ip) {
        String value = ip.trim();
        if (value.startsWith("[") && value.endsWith("]")) {
            value = value.substring(1, value.length() - 1);
        }
        if ("0:0:0:0:0:0:0:1".equals(value) || "::1".equals(value)) {
            return "127.0.0.1";
        }
        return value;
    }

    private static boolean cidrMatches(String ip, String cidr) {
        try {
            String[] parts = cidr.split("/", 2);
            int prefix = Integer.parseInt(parts[1]);
            byte[] target = InetAddress.getByName(ip).getAddress();
            byte[] network = InetAddress.getByName(parts[0]).getAddress();
            if (target.length != network.length || prefix < 0 || prefix > target.length * 8) {
                return false;
            }
            for (int i = 0; i < target.length; i++) {
                int bits = Math.min(8, Math.max(0, prefix - i * 8));
                if (bits == 0) {
                    break;
                }
                int mask = (0xFF << (8 - bits)) & 0xFF;
                if ((target[i] & mask) != (network[i] & mask)) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean constantTimeEquals(String expected, String provided) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), provided.getBytes(StandardCharsets.UTF_8));
    }

    private static String normalizePath(String pathInfo) {
        if (pathInfo == null || pathInfo.isEmpty()) {
            return "/";
        }
        return pathInfo;
    }

    private static int intParam(HttpServletRequest req, String name, int defaultValue, int min, int max) {
        String raw = req.getParameter(name);
        if (raw == null || raw.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            return Math.max(min, Math.min(max, value));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private void writeSuccess(HttpServletResponse resp, Object data) throws IOException {
        String requestId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        writeJson(resp, 200, GatewayResponse.success(data, requestId));
    }

    private void writeError(HttpServletResponse resp, int status, String code, String message) throws IOException {
        String requestId = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        writeJson(resp, status, new GatewayResponse(String.valueOf(status), message, null, requestId));
    }

    private void writeJson(HttpServletResponse resp, int status, GatewayResponse payload) throws IOException {
        if (resp.isCommitted()) {
            return;
        }
        resp.setStatus(status);
        resp.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json; charset=utf-8");
        byte[] bytes = gson.toJson(payload).getBytes(StandardCharsets.UTF_8);
        resp.getOutputStream().write(bytes);
        resp.getOutputStream().flush();
    }

    private void writeHtml(HttpServletResponse resp, byte[] page) throws IOException {
        resp.setStatus(200);
        resp.setCharacterEncoding("UTF-8");
        resp.setContentType("text/html; charset=utf-8");
        resp.getOutputStream().write(page);
        resp.getOutputStream().flush();
    }

    private byte[] loadPage() throws IOException {
        InputStream in = GatewayAdminServlet.class.getResourceAsStream("/gateway-admin/index.html");
        if (in == null) {
            return "<html><body><h1>Gateway Admin page not found</h1></body></html>".getBytes(StandardCharsets.UTF_8);
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static final class CredentialRoute {
        final int type;
        final String rawAppId;

        CredentialRoute(int type, String rawAppId) {
            this.type = type;
            this.rawAppId = rawAppId;
        }
    }
}
