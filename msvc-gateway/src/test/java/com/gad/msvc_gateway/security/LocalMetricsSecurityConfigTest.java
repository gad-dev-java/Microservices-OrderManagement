package com.gad.msvc_gateway.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.cloud.config.enabled=false",
        "eureka.client.enabled=false",
        "custom.path=/api/v1",
        "management.tracing.export.enabled=false"
})
@ActiveProfiles({"test", "observability-local"})
@AutoConfigureWebTestClient
@Import(LocalMetricsSecurityConfigTest.FallbackSecurity.class)
class LocalMetricsSecurityConfigTest {
    @Autowired private WebTestClient web;

    @Test
    void exposesPrometheusMetricsWithApplicationLabels() {
        web.get().uri("/actuator/prometheus").exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> org.assertj.core.api.Assertions.assertThat(body)
                        .contains("jvm_memory_used_bytes", "application=\"msvc-gateway\""));
    }

    @Test
    void doesNotPermitPostToTheMetricsEndpoint() {
        web.post().uri("/actuator/prometheus").exchange()
                .expectStatus().is4xxClientError();
    }

    @Test
    void doesNotPermitOtherActuatorEndpoints() {
        web.get().uri("/actuator/env").exchange()
                .expectStatus().is4xxClientError();
    }

    @Test
    void doesNotPermitProtectedBusinessEndpoints() {
        web.post().uri("/api/v1/orders").exchange()
                .expectStatus().is4xxClientError();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FallbackSecurity {
        @Bean
        SecurityWebFilterChain fallbackSecurity(ServerHttpSecurity http) {
            return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                    .authorizeExchange(exchanges -> exchanges.anyExchange().denyAll())
                    .build();
        }
    }
}
