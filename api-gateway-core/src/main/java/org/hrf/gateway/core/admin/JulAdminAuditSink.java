package org.hrf.gateway.core.admin;

import java.util.logging.Logger;

/** Default audit sink writing one safe single-line record per event via JUL. */
public class JulAdminAuditSink implements AdminAuditSink {

    private static final Logger AUDIT = Logger.getLogger("org.hrf.gateway.core.admin.audit");

    @Override
    public void record(AdminAuditEvent event) {
        if (event == null) {
            return;
        }
        StringBuilder line = new StringBuilder();
        line.append("timestamp=").append(event.getTimestamp());
        line.append(" action=").append(safe(event.getAction()));
        line.append(" appId=").append(safe(event.getAppId()));
        line.append(" remoteIp=").append(safe(event.getRemoteIp()));
        line.append(" result=").append(safe(event.getResult()));
        line.append(" error=").append(safe(event.getError()));
        line.append(" changedFields=").append(safe(event.getChangedFields()));
        line.append(" enabled=").append(event.isEnabled());
        line.append(" allowedApiCount=").append(event.getAllowedApiCount());
        line.append(" expiresAt=").append(event.getExpiresAt());
        line.append(" source=").append(safe(event.getSource()));
        AUDIT.info(line.toString());
    }

    private static String safe(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\r', ' ').replace('\n', ' ');
    }
}
