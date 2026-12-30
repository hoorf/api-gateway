package org.hrf.gateway.core.config;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Resolved settings for the built-in monitoring admin endpoint.
 */
public class AdminSettings {

    private boolean enabled;
    private String token = "";
    private Set<String> ipAllowlist = Collections.emptySet();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token == null ? "" : token;
    }

    public Set<String> getIpAllowlist() {
        return ipAllowlist;
    }

    public void setIpAllowlist(Set<String> ipAllowlist) {
        this.ipAllowlist = ipAllowlist == null ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<String>(ipAllowlist));
    }
}
