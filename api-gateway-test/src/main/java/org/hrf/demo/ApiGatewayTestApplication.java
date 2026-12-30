package org.hrf.demo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * The gateway Servlet and admin endpoint are registered automatically by
 * api-gateway-core's Spring Boot auto-configuration.
 */
@SpringBootApplication
public class ApiGatewayTestApplication {

    public static void main(String[] args) {
        SpringApplication.run(ApiGatewayTestApplication.class, args);
    }
}
