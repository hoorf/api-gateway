package org.hrf.gateway.core;

import org.hrf.Authentication;
import org.hrf.gateway.spi.ConcurrencyLimiter;
import org.hrf.gateway.spi.CredentialStore;
import org.hrf.gateway.spi.Invoker;
import org.hrf.gateway.spi.MetricsCollector;
import org.hrf.gateway.spi.NonceStore;
import org.hrf.gateway.spi.QuotaCounter;
import org.hrf.gateway.spi.RateLimiter;

/**
 * Optional SPI overrides for {@link GatewayEngine}. A null field means the
 * engine should create the default implementation according to
 * {@code gateway.mode}. Components supplied here are owned by the caller
 * (for example the Spring container) and are never closed or stopped by the
 * engine; the engine only closes components it created itself.
 */
public final class GatewayComponents {

    private final Invoker invoker;
    private final Authentication authentication;
    private final CredentialStore credentialStore;
    private final MetricsCollector metricsCollector;
    private final NonceStore nonceStore;
    private final RateLimiter rateLimiter;
    private final QuotaCounter quotaCounter;
    private final ConcurrencyLimiter concurrencyLimiter;

    private GatewayComponents(Builder builder) {
        this.invoker = builder.invoker;
        this.authentication = builder.authentication;
        this.credentialStore = builder.credentialStore;
        this.metricsCollector = builder.metricsCollector;
        this.nonceStore = builder.nonceStore;
        this.rateLimiter = builder.rateLimiter;
        this.quotaCounter = builder.quotaCounter;
        this.concurrencyLimiter = builder.concurrencyLimiter;
    }

    public Invoker getInvoker() {
        return invoker;
    }

    public Authentication getAuthentication() {
        return authentication;
    }

    public CredentialStore getCredentialStore() {
        return credentialStore;
    }

    public MetricsCollector getMetricsCollector() {
        return metricsCollector;
    }

    public NonceStore getNonceStore() {
        return nonceStore;
    }

    public RateLimiter getRateLimiter() {
        return rateLimiter;
    }

    public QuotaCounter getQuotaCounter() {
        return quotaCounter;
    }

    public ConcurrencyLimiter getConcurrencyLimiter() {
        return concurrencyLimiter;
    }

    public static GatewayComponents empty() {
        return new Builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {

        private Invoker invoker;
        private Authentication authentication;
        private CredentialStore credentialStore;
        private MetricsCollector metricsCollector;
        private NonceStore nonceStore;
        private RateLimiter rateLimiter;
        private QuotaCounter quotaCounter;
        private ConcurrencyLimiter concurrencyLimiter;

        private Builder() {
        }

        public Builder invoker(Invoker invoker) {
            this.invoker = invoker;
            return this;
        }

        public Builder authentication(Authentication authentication) {
            this.authentication = authentication;
            return this;
        }

        public Builder credentialStore(CredentialStore credentialStore) {
            this.credentialStore = credentialStore;
            return this;
        }

        public Builder metricsCollector(MetricsCollector metricsCollector) {
            this.metricsCollector = metricsCollector;
            return this;
        }

        public Builder nonceStore(NonceStore nonceStore) {
            this.nonceStore = nonceStore;
            return this;
        }

        public Builder rateLimiter(RateLimiter rateLimiter) {
            this.rateLimiter = rateLimiter;
            return this;
        }

        public Builder quotaCounter(QuotaCounter quotaCounter) {
            this.quotaCounter = quotaCounter;
            return this;
        }

        public Builder concurrencyLimiter(ConcurrencyLimiter concurrencyLimiter) {
            this.concurrencyLimiter = concurrencyLimiter;
            return this;
        }

        public GatewayComponents build() {
            return new GatewayComponents(this);
        }
    }
}
