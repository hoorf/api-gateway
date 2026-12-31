package org.hrf.gateway.core.auth;

import java.util.Map;

/** Persistence abstraction for dynamic credential records. */
public interface CredentialStateStore {

    /** Loads persisted dynamic records; returns an empty map when no state exists yet. */
    Map<String, DynamicRecord> load();

    /** Persists the complete dynamic records snapshot. */
    void save(Map<String, DynamicRecord> records);
}
