package org.hrf.gateway.core.config;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Atomic holder for the current immutable settings snapshot.
 */
public class SettingsHolder {

    private final AtomicReference<GatewaySettings> reference;

    public SettingsHolder(GatewaySettings initial) {
        this.reference = new AtomicReference<GatewaySettings>(initial);
    }

    public GatewaySettings get() {
        return reference.get();
    }

    public void set(GatewaySettings settings) {
        reference.set(settings);
    }
}
