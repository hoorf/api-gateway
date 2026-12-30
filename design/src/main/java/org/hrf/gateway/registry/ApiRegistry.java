package org.hrf.gateway.registry;

import org.hrf.gateway.model.ApiDefinition;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Thread-safe API registry holding an immutable snapshot that can be swapped
 * atomically on config refresh. Duplicate API names fail fast.
 */
public class ApiRegistry {

    private volatile Map<String, ApiDefinition> snapshot = Collections.emptyMap();

    public ApiRegistry() {
    }

    public ApiRegistry(Collection<ApiDefinition> definitions) {
        replaceAll(definitions);
    }

    public synchronized void replaceAll(Collection<ApiDefinition> definitions) {
        Map<String, ApiDefinition> next = new LinkedHashMap<String, ApiDefinition>();
        if (definitions != null) {
            for (ApiDefinition definition : definitions) {
                if (definition == null) {
                    continue;
                }
                String name = definition.getApiName();
                if (name == null || name.trim().isEmpty()) {
                    throw new IllegalStateException("API name must not be empty");
                }
                if (next.put(name, definition) != null) {
                    throw new IllegalStateException("Duplicate api name: " + name);
                }
            }
        }
        this.snapshot = Collections.unmodifiableMap(next);
    }

    public ApiDefinition get(String apiName) {
        return apiName == null ? null : snapshot.get(apiName);
    }

    public boolean contains(String apiName) {
        return apiName != null && snapshot.containsKey(apiName);
    }

    public Collection<ApiDefinition> all() {
        return snapshot.values();
    }

    public Map<String, ApiDefinition> asMap() {
        return snapshot;
    }

    public int size() {
        return snapshot.size();
    }
}
