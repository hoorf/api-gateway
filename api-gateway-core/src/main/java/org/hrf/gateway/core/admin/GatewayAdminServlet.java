package org.hrf.gateway.core.admin;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.hrf.gateway.core.config.AdminSettings;
import org.hrf.gateway.core.config.GatewaySettings;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.model.AccessRecord;
import org.hrf.gateway.model.ErrorCode;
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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Built-in monitoring admin endpoint: serves a self-contained static page and
 * JSON APIs ({@code /api/overview}, {@code /api/metrics}, {@code /api/logs},
 * {@code /api/reload}) protected by an independent admin token and IP
 * allowlist.
 */
public class GatewayAdminServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private static final String HEADER_TOKEN = "X-Admin-Token";

    private final SettingsHolder settingsHolder;
    private final MetricsCollector metricsCollector;
    private final Runnable refreshAction;
    private final Gson gson = new GsonBuilder().serializeNulls().create();

    public GatewayAdminServlet(SettingsHolder settingsHolder, MetricsCollector metricsCollector,
                               Runnable refreshAction) {
        this.settingsHolder = settingsHolder;
        this.metricsCollector = metricsCollector;
        this.refreshAction = refreshAction;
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
}
