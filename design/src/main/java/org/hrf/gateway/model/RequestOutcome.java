package org.hrf.gateway.model;

/**
 * Outcome category recorded by monitoring / access logs.
 */
public enum RequestOutcome {
    SUCCESS,
    AUTH_FAILED,
    FORBIDDEN,
    RATE_LIMITED,
    QUOTA_EXCEEDED,
    CONCURRENCY_REJECTED,
    PARAM_ERROR,
    API_NOT_FOUND,
    SYSTEM_ERROR
}
