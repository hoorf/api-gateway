package org.hrf.gateway.core.handler;

import org.hrf.gateway.model.AccessRecord;
import org.hrf.gateway.model.ErrorCode;
import org.hrf.gateway.model.GatewayContext;
import org.hrf.gateway.model.RequestOutcome;

/**
 * Builds an {@link AccessRecord} from a completed {@link GatewayContext}.
 */
public final class AccessRecords {

    private AccessRecords() {
    }

    public static AccessRecord from(GatewayContext ctx) {
        ErrorCode code = ctx.getErrorCode();
        RequestOutcome outcome = ctx.getOutcome();
        if (outcome == null) {
            outcome = GatewayContext.outcomeFor(code);
        }
        int status = code == null || code == ErrorCode.SUCCESS ? 200 : code.getHttpStatus();
        return new AccessRecord(System.currentTimeMillis(), ctx.getRequestId(), ctx.getAppId(),
                ctx.getApiName(), ctx.getClientIp(), ctx.getElapsedMs(), outcome, status, ctx.getErrorMessage());
    }
}
