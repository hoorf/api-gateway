package org.hrf.gateway.spi;

import org.hrf.gateway.model.AccessRecord;
import org.hrf.gateway.model.MetricsSnapshot;

import java.util.List;

/**
 * Monitoring SPI. Request threads only perform non-blocking writes; background
 * aggregation builds snapshots for the admin APIs.
 */
public interface MetricsCollector {

    void requestStarted();

    void requestCompleted(AccessRecord record);

    MetricsSnapshot snapshot(int windowSeconds);

    List<AccessRecord> recentLogs(int limit);

    default void stop() {
    }
}
