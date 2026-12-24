package com.gad.msvc_gateway.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR;

@ExtendWith(OutputCaptureExtension.class)
class GatewayFallbackControllerTest {
    private final WebTestClient web = WebTestClient.bindToController(new GatewayFallbackController()).build();

    @ParameterizedTest
    @CsvSource({
            "GET,products", "POST,products", "GET,oauth", "POST,oauth",
            "GET,orders", "POST,orders", "PUT,orders", "DELETE,orders",
            "GET,order-details", "POST,order-details", "GET,customers", "POST,customers", "PUT,customers"
    })
    void returnsServiceUnavailableForMethodsForwardedByGatewayRoutes(String method, String service) {
        web.method(HttpMethod.valueOf(method)).uri("/api/v1/fallback/" + service).exchange()
                .expectStatus().isEqualTo(503)
                .expectBody()
                .jsonPath("$.status").isEqualTo(503)
                .jsonPath("$.data").isEmpty()
                .jsonPath("$.errors.error").isEqualTo("Fallback triggered at gateway");
    }

    @Test
    void logsTheOriginalFailureTypeWithoutExposingItsMessage(CapturedOutput output) {
        var withFailure = WebTestClient.bindToController(new GatewayFallbackController())
                .webFilter((exchange, chain) -> {
                    exchange.getAttributes().put(CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR,
                            new TimeoutException("sensitive-upstream-details"));
                    return chain.filter(exchange);
                }).build();

        withFailure.get().uri("/api/v1/fallback/products").exchange()
                .expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.errors.error").isEqualTo("Fallback triggered at gateway");

        assertThat(output.getOut()).contains("service=products", "method=GET", "cause=TimeoutException")
                .doesNotContain("sensitive-upstream-details");
    }
}
