package org.hrf.gateway.core;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * Legacy handler facade delegating to {@link GatewayEngine}.
 *
 * @deprecated use {@link ApiServlet} / {@link GatewayEngine} directly.
 */
@Deprecated
public class ApiHandler {

    private final GatewayEngine engine;

    public ApiHandler(GatewayEngine engine) {
        this.engine = engine;
    }

    public ApiHandler() {
        this.engine = null;
    }

    public void doHandler(HttpServletRequest req, HttpServletResponse resp) {
        if (engine == null) {
            GatewayEngine.writeStartupError(resp, "ApiHandler is not bound to a GatewayEngine");
            return;
        }
        engine.handle(req, resp);
    }
}
