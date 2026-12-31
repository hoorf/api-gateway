package org.hrf.gateway.core.admin;

/** Sink receiving credential mutation audit events (never contains secrets). */
public interface AdminAuditSink {

    void record(AdminAuditEvent event);
}
