package org.hrf.gateway.core.handler;

import org.hrf.Authentication;
import org.hrf.BeforeHandler;
import org.hrf.gateway.core.config.SettingsHolder;
import org.hrf.gateway.model.AuthMode;
import org.hrf.gateway.model.AuthResult;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;

/**
 * Pre-handler that applies the API auth mode and delegates the actual
 * verification to the configured {@link Authentication} SPI.
 */
public class AuthenticationHandler implements BeforeHandler {

    public static final int ORDER = 20;

    private final Authentication authentication;
    private final SettingsHolder settingsHolder;

    public AuthenticationHandler(Authentication authentication) {
        this(authentication, null);
    }

    public AuthenticationHandler(Authentication authentication, SettingsHolder settingsHolder) {
        this.authentication = authentication;
        this.settingsHolder = settingsHolder;
    }

    @Override
    public int order() {
        return ORDER;
    }

    @Override
    public boolean preHandle(GatewayContext ctx) {
        AuthMode mode = ctx.getApiDefinition() == null ? AuthMode.NONE : ctx.getApiDefinition().getAuthMode();
        if (mode == AuthMode.NONE) {
            return true;
        }
        if (mode == AuthMode.OPTIONAL && !hasAnyAuthHeader(ctx)) {
            return true;
        }
        AuthResult result = authentication.authenticate(ctx);
        if (result == null || !result.isSuccess()) {
            ErrorCode code = result == null ? ErrorCode.UNAUTHORIZED : result.getErrorCode();
            String message = result == null ? "authentication failed" : result.getMessage();
            ctx.setOutcome(org.hrf.gateway.model.GatewayContext.outcomeFor(code));
            return ctx.reject(code, message);
        }
        ctx.setAppId(result.getAppId());
        return true;
    }

    private boolean hasAnyAuthHeader(GatewayContext ctx) {
        return ctx.getRequest().getHeader("X-App-Id") != null
                || ctx.getRequest().getHeader("X-Timestamp") != null
                || ctx.getRequest().getHeader("X-Nonce") != null
                || ctx.getRequest().getHeader("X-Signature") != null;
    }
}
