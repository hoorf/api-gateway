package org.hrf.gateway.model;

/**
 * How the target API is invoked.
 */
public enum InvokeType {
    /** Invoke a local Spring bean method discovered through @MappingApi. */
    LOCAL,
    /** Invoke a remote HTTP target described by the API rule. */
    REMOTE_HTTP
}
