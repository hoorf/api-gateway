package org.hrf.gateway.spi;

/**
 * In-flight permit returned by {@link ConcurrencyLimiter}. Release must be
 * idempotent because it is called from the post-handler / finally path.
 */
public interface ConcurrencyPermit {

    void release();

    boolean isReleased();
}
