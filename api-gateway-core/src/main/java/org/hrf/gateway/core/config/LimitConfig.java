package org.hrf.gateway.core.config;

/**
 * Rate/quota/concurrency/timeout settings. A {@code null} field means
 * "not configured at this level" so it can be inherited / overridden.
 */
public class LimitConfig {

    private Long qps;
    private Long burst;
    private Long dailyQuota;
    private Long monthlyQuota;
    private Integer maxConcurrency;
    private Long timeoutMs;
    private Long waitTimeoutMs;
    private String concurrencyKey;

    public Long getQps() {
        return qps;
    }

    public void setQps(Long qps) {
        this.qps = qps;
    }

    public Long getBurst() {
        return burst;
    }

    public void setBurst(Long burst) {
        this.burst = burst;
    }

    public Long getDailyQuota() {
        return dailyQuota;
    }

    public void setDailyQuota(Long dailyQuota) {
        this.dailyQuota = dailyQuota;
    }

    public Long getMonthlyQuota() {
        return monthlyQuota;
    }

    public void setMonthlyQuota(Long monthlyQuota) {
        this.monthlyQuota = monthlyQuota;
    }

    public Integer getMaxConcurrency() {
        return maxConcurrency;
    }

    public void setMaxConcurrency(Integer maxConcurrency) {
        this.maxConcurrency = maxConcurrency;
    }

    public Long getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(Long timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public Long getWaitTimeoutMs() {
        return waitTimeoutMs;
    }

    public void setWaitTimeoutMs(Long waitTimeoutMs) {
        this.waitTimeoutMs = waitTimeoutMs;
    }

    public String getConcurrencyKey() {
        return concurrencyKey;
    }

    public void setConcurrencyKey(String concurrencyKey) {
        this.concurrencyKey = concurrencyKey;
    }

    /** Overlay non-null values from {@code override} onto this config. */
    public void mergeFrom(LimitConfig override) {
        if (override == null) {
            return;
        }
        if (override.getQps() != null) {
            this.qps = override.getQps();
        }
        if (override.getBurst() != null) {
            this.burst = override.getBurst();
        }
        if (override.getDailyQuota() != null) {
            this.dailyQuota = override.getDailyQuota();
        }
        if (override.getMonthlyQuota() != null) {
            this.monthlyQuota = override.getMonthlyQuota();
        }
        if (override.getMaxConcurrency() != null) {
            this.maxConcurrency = override.getMaxConcurrency();
        }
        if (override.getTimeoutMs() != null) {
            this.timeoutMs = override.getTimeoutMs();
        }
        if (override.getWaitTimeoutMs() != null) {
            this.waitTimeoutMs = override.getWaitTimeoutMs();
        }
        if (override.getConcurrencyKey() != null && !override.getConcurrencyKey().isEmpty()) {
            this.concurrencyKey = override.getConcurrencyKey();
        }
    }

    public LimitConfig copy() {
        LimitConfig copy = new LimitConfig();
        copy.qps = qps;
        copy.burst = burst;
        copy.dailyQuota = dailyQuota;
        copy.monthlyQuota = monthlyQuota;
        copy.maxConcurrency = maxConcurrency;
        copy.timeoutMs = timeoutMs;
        copy.waitTimeoutMs = waitTimeoutMs;
        copy.concurrencyKey = concurrencyKey;
        return copy;
    }
}
