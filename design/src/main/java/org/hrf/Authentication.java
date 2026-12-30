package org.hrf;

import org.hrf.gateway.model.AuthResult;
import org.hrf.gateway.model.GatewayContext;

/**
 * Authentication contract. The default implementation verifies an
 * AppKey + HMAC-SHA256 signature; Bearer/JWT can be plugged in by implementing
 * this interface.
 */
public interface Authentication {

    AuthResult authenticate(GatewayContext ctx);
}
