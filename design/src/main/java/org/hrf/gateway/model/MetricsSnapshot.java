package org.hrf.gateway.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Aggregated monitoring snapshot returned by the admin JSON API.
 */
public class MetricsSnapshot {

    private long collectedAt;
    private int windowSeconds;
    private long totalRequests;
    private double qps;
    private double successRate;
    private double errorRate;
    private int inFlight;
    private long p50Ms;
    private long p95Ms;
    private long p99Ms;
    private long droppedRecords;
    private Map<String, Long> outcomeCounts = new LinkedHashMap<String, Long>();
    private List<TimeSeriesPoint> series = new ArrayList<TimeSeriesPoint>();
    private List<ApiMetric> apis = new ArrayList<ApiMetric>();

    public long getCollectedAt() {
        return collectedAt;
    }

    public void setCollectedAt(long collectedAt) {
        this.collectedAt = collectedAt;
    }

    public int getWindowSeconds() {
        return windowSeconds;
    }

    public void setWindowSeconds(int windowSeconds) {
        this.windowSeconds = windowSeconds;
    }

    public long getTotalRequests() {
        return totalRequests;
    }

    public void setTotalRequests(long totalRequests) {
        this.totalRequests = totalRequests;
    }

    public double getQps() {
        return qps;
    }

    public void setQps(double qps) {
        this.qps = qps;
    }

    public double getSuccessRate() {
        return successRate;
    }

    public void setSuccessRate(double successRate) {
        this.successRate = successRate;
    }

    public double getErrorRate() {
        return errorRate;
    }

    public void setErrorRate(double errorRate) {
        this.errorRate = errorRate;
    }

    public int getInFlight() {
        return inFlight;
    }

    public void setInFlight(int inFlight) {
        this.inFlight = inFlight;
    }

    public long getP50Ms() {
        return p50Ms;
    }

    public void setP50Ms(long p50Ms) {
        this.p50Ms = p50Ms;
    }

    public long getP95Ms() {
        return p95Ms;
    }

    public void setP95Ms(long p95Ms) {
        this.p95Ms = p95Ms;
    }

    public long getP99Ms() {
        return p99Ms;
    }

    public void setP99Ms(long p99Ms) {
        this.p99Ms = p99Ms;
    }

    public long getDroppedRecords() {
        return droppedRecords;
    }

    public void setDroppedRecords(long droppedRecords) {
        this.droppedRecords = droppedRecords;
    }

    public Map<String, Long> getOutcomeCounts() {
        return outcomeCounts;
    }

    public void setOutcomeCounts(Map<String, Long> outcomeCounts) {
        this.outcomeCounts = outcomeCounts;
    }

    public List<TimeSeriesPoint> getSeries() {
        return series;
    }

    public void setSeries(List<TimeSeriesPoint> series) {
        this.series = series;
    }

    public List<ApiMetric> getApis() {
        return apis;
    }

    public void setApis(List<ApiMetric> apis) {
        this.apis = apis;
    }

    public static class TimeSeriesPoint {
        private long timestamp;
        private long count;
        private long successCount;
        private long errorCount;
        private double avgMs;
        private long p95Ms;

        public long getTimestamp() {
            return timestamp;
        }

        public void setTimestamp(long timestamp) {
            this.timestamp = timestamp;
        }

        public long getCount() {
            return count;
        }

        public void setCount(long count) {
            this.count = count;
        }

        public long getSuccessCount() {
            return successCount;
        }

        public void setSuccessCount(long successCount) {
            this.successCount = successCount;
        }

        public long getErrorCount() {
            return errorCount;
        }

        public void setErrorCount(long errorCount) {
            this.errorCount = errorCount;
        }

        public double getAvgMs() {
            return avgMs;
        }

        public void setAvgMs(double avgMs) {
            this.avgMs = avgMs;
        }

        public long getP95Ms() {
            return p95Ms;
        }

        public void setP95Ms(long p95Ms) {
            this.p95Ms = p95Ms;
        }
    }

    public static class ApiMetric {
        private String apiName;
        private long count;
        private long errorCount;
        private double successRate;
        private long p95Ms;

        public String getApiName() {
            return apiName;
        }

        public void setApiName(String apiName) {
            this.apiName = apiName;
        }

        public long getCount() {
            return count;
        }

        public void setCount(long count) {
            this.count = count;
        }

        public long getErrorCount() {
            return errorCount;
        }

        public void setErrorCount(long errorCount) {
            this.errorCount = errorCount;
        }

        public double getSuccessRate() {
            return successRate;
        }

        public void setSuccessRate(double successRate) {
            this.successRate = successRate;
        }

        public long getP95Ms() {
            return p95Ms;
        }

        public void setP95Ms(long p95Ms) {
            this.p95Ms = p95Ms;
        }
    }
}
