package org.hrf.gateway.core.autoconfigure;

import org.hrf.Authentication;
import org.hrf.gateway.core.ApiServlet;
import org.hrf.gateway.core.GatewayComponents;
import org.hrf.gateway.core.GatewayEngine;
import org.hrf.gateway.core.admin.GatewayAdminServlet;
import org.hrf.gateway.core.config.GatewayProperties;
import org.hrf.gateway.spi.ConcurrencyLimiter;
import org.hrf.gateway.spi.CredentialStore;
import org.hrf.gateway.spi.Invoker;
import org.hrf.gateway.spi.MetricsCollector;
import org.hrf.gateway.spi.NonceStore;
import org.hrf.gateway.spi.QuotaCounter;
import org.hrf.gateway.spi.RateLimiter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;

/**
 * Spring Boot auto-configuration: plug-and-play gateway engine, {@code /api}
 * servlet and optional {@code /gateway-admin/*} monitoring servlet.
 */
@Configuration
@EnableConfigurationProperties(GatewayProperties.class)
@ConditionalOnProperty(prefix = "gateway", name = "enabled", havingValue = "true", matchIfMissing = true)
public class GatewayAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public GatewayComponents gatewayComponents(
            ObjectProvider<Invoker> invokerProvider,
            ObjectProvider<Authentication> authenticationProvider,
            ObjectProvider<CredentialStore> credentialStoreProvider,
            ObjectProvider<MetricsCollector> metricsCollectorProvider,
            ObjectProvider<NonceStore> nonceStoreProvider,
            ObjectProvider<RateLimiter> rateLimiterProvider,
            ObjectProvider<QuotaCounter> quotaCounterProvider,
            ObjectProvider<ConcurrencyLimiter> concurrencyLimiterProvider) {
        // Only user-declared SPI beans are collected; defaults are created by
        // the engine and owned by it (standalone never initializes Redis).
        return GatewayComponents.builder()
                .invoker(invokerProvider.getIfAvailable())
                .authentication(authenticationProvider.getIfAvailable())
                .credentialStore(credentialStoreProvider.getIfAvailable())
                .metricsCollector(metricsCollectorProvider.getIfAvailable())
                .nonceStore(nonceStoreProvider.getIfAvailable())
                .rateLimiter(rateLimiterProvider.getIfAvailable())
                .quotaCounter(quotaCounterProvider.getIfAvailable())
                .concurrencyLimiter(concurrencyLimiterProvider.getIfAvailable())
                .build();
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public GatewayEngine gatewayEngine(ApplicationContext applicationContext, Environment environment,
                                       GatewayProperties properties, GatewayComponents components) {
        ConfigurableEnvironment env = environment instanceof ConfigurableEnvironment
                ? (ConfigurableEnvironment) environment : new org.springframework.core.env.StandardEnvironment();
        return GatewayEngine.create(applicationContext, env, properties, components);
    }

    @Bean
    @ConditionalOnMissingBean(name = "gatewayApiServletRegistration")
    @ConditionalOnProperty(prefix = "gateway.servlet", name = "enabled", havingValue = "true", matchIfMissing = true)
    public ServletRegistrationBean gatewayApiServletRegistration(GatewayEngine engine, GatewayProperties properties) {
        ServletRegistrationBean registration = new ServletRegistrationBean(new ApiServlet(engine));
        registration.addUrlMappings(properties.getServletMapping());
        registration.setLoadOnStartup(1);
        return registration;
    }

    @Bean
    @ConditionalOnMissingBean(name = "gatewayAdminServletRegistration")
    @ConditionalOnProperty(prefix = "gateway.admin", name = "enabled", havingValue = "true")
    public ServletRegistrationBean gatewayAdminServletRegistration(final GatewayEngine engine,
                                                                   GatewayProperties properties) {
        GatewayAdminServlet servlet = new GatewayAdminServlet(engine.getSettingsHolder(),
                engine.getMetricsCollector(), new Runnable() {
            @Override
            public void run() {
                engine.refreshConfig();
            }
        }, engine.getCredentialAdminService());
        ServletRegistrationBean registration = new ServletRegistrationBean(servlet);
        registration.addUrlMappings(properties.getAdminServletMapping());
        registration.setLoadOnStartup(1);
        return registration;
    }
}
