package org.hrf.gateway.core.autoconfigure;

import org.hrf.gateway.core.ApiServlet;
import org.hrf.gateway.core.GatewayEngine;
import org.hrf.gateway.core.admin.GatewayAdminServlet;
import org.hrf.gateway.core.config.GatewayProperties;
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
    public GatewayEngine gatewayEngine(ApplicationContext applicationContext, Environment environment,
                                       GatewayProperties properties) {
        ConfigurableEnvironment env = environment instanceof ConfigurableEnvironment
                ? (ConfigurableEnvironment) environment : new org.springframework.core.env.StandardEnvironment();
        return GatewayEngine.create(applicationContext, env, properties);
    }

    @Bean
    @ConditionalOnMissingBean(name = "gatewayApiServletRegistration")
    @ConditionalOnProperty(prefix = "gateway.servlet", name = "enabled", havingValue = "true", matchIfMissing = true)
    public ServletRegistrationBean gatewayApiServletRegistration(GatewayEngine engine,
                                                                 GatewayProperties properties) {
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
        });
        ServletRegistrationBean registration = new ServletRegistrationBean(servlet);
        registration.addUrlMappings(properties.getAdminServletMapping());
        registration.setLoadOnStartup(1);
        return registration;
    }
}
