package com.gad.msvc_gateway.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration(proxyBeanMethods = false)
public class GatewayHttpClientConfiguration {
    private static final Logger log = LoggerFactory.getLogger(GatewayHttpClientConfiguration.class);

    @Bean
    HttpClientCustomizer initializeHttpClientBeforeTraffic() {
        return httpClient -> {
            // Subscribe and await initialization on the startup thread, outside a route's TimeLimiter.
            // Warm the actual Gateway client so its connection pool, TLS and proxy settings are retained.
            httpClient.warmup().block(Duration.ofSeconds(30));
            log.info("Gateway HTTP client resources initialized before accepting traffic");
            return httpClient;
        };
    }
}
