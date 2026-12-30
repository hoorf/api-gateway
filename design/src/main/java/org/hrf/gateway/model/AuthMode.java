package org.hrf.gateway.model;

/**
 * Authentication requirement for an API.
 */
public enum AuthMode {
    /** No authentication required. */
    NONE,
    /** Verify credentials when supplied, otherwise continue anonymously. */
    OPTIONAL,
    /** Credentials must be supplied and valid. */
    REQUIRED
}
