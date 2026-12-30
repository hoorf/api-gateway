package org.hrf.gateway.core;

import org.hrf.gateway.core.config.GatewayProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.StandardEnvironment;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * Gateway entry Servlet ({@code /api} by default). Usually registered by the
 * Spring Boot auto-configuration; keep a no-arg constructor for manual legacy
 * registration through Spring's root WebApplicationContext.
 */
public class ApiServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    private GatewayEngine engine;

    public ApiServlet() {
    }

    public ApiServlet(GatewayEngine engine) {
        this.engine = engine;
    }

    @Override
    public void init() throws ServletException {
        super.init();
        if (engine != null) {
            return;
        }
        Object root = getServletContext() == null ? null
                : getServletContext().getAttribute("org.springframework.web.context.WebApplicationContext.ROOT");
        if (!(root instanceof ApplicationContext)) {
            if (ApiContext.getSpringContext() != null) {
                root = ApiContext.getSpringContext();
            }
        }
        if (root instanceof ApplicationContext) {
            ApplicationContext context = (ApplicationContext) root;
            Environment environment = context instanceof ConfigurableEnvironment ? (ConfigurableEnvironment) context
                    : (context.getEnvironment() != null ? context.getEnvironment() : new StandardEnvironment());
            GatewayProperties properties = null;
            try {
                properties = context.getBean(GatewayProperties.class);
            } catch (Exception ignored) {
                properties = new GatewayProperties();
            }
            this.engine = GatewayEngine.create(context, environment, properties);
            this.engine.ensureInitialized();
        }
    }

    private GatewayEngine requireEngine(HttpServletResponse resp) throws IOException {
        if (engine == null) {
            GatewayEngine.writeStartupError(resp, "ApiServlet is not initialized with a GatewayEngine");
        }
        return engine;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        GatewayEngine e = requireEngine(resp);
        if (e != null) {
            handleSafely(e, req, resp);
        }
    }

    @Override
    protected void doHead(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        GatewayEngine e = requireEngine(resp);
        if (e != null) {
            handleSafely(e, req, resp);
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        GatewayEngine e = requireEngine(resp);
        if (e != null) {
            handleSafely(e, req, resp);
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        GatewayEngine e = requireEngine(resp);
        if (e != null) {
            handleSafely(e, req, resp);
        }
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        GatewayEngine e = requireEngine(resp);
        if (e != null) {
            handleSafely(e, req, resp);
        }
    }

    @Override
    protected void doOptions(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        GatewayEngine e = requireEngine(resp);
        if (e != null) {
            handleSafely(e, req, resp);
        }
    }

    @Override
    protected void doTrace(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        GatewayEngine e = requireEngine(resp);
        if (e != null) {
            handleSafely(e, req, resp);
        }
    }

    private void handleSafely(GatewayEngine gatewayEngine, HttpServletRequest req, HttpServletResponse resp) {
        try {
            gatewayEngine.handle(req, resp);
        } catch (Exception e) {
            GatewayEngine.writeStartupError(resp, "gateway initialization failed: " + e.getMessage());
        }
    }
}
