package com.gad.msvc_gateway.controller;

import com.gad.msvc_gateway.MsvcGatewayApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.cloud.circuitbreaker.resilience4j.ReactiveResilience4JCircuitBreakerFactory;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import org.springframework.cloud.loadbalancer.core.CachingServiceInstanceListSupplier;
import org.springframework.cloud.loadbalancer.core.DelegatingServiceInstanceListSupplier;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = MsvcGatewayApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.cloud.config.enabled=false", "eureka.client.enabled=false",
        "resilience4j.timelimiter.instances.ForcedTimeout.timeout-duration=100ms",
        "resilience4j.timelimiter.instances.LegacyOneSecond.timeout-duration=1s"
})
@ActiveProfiles("test")
@AutoConfigureWebTestClient
@Import(GatewayCircuitBreakerTest.Routes.class)
class GatewayCircuitBreakerTest {
    @Autowired private WebTestClient web;
    @Autowired private ReactiveResilience4JCircuitBreakerFactory factory;
    @Autowired private LoadBalancerClientFactory loadBalancerClients;

    @Test
    void initializesServiceContextsBeforeTheFirstBusinessRequest() {
        assertThat(loadBalancerClients.getContextNames()).contains(
                "msvc-products", "msvc-customer", "msvc-orders", "msvc-details-order", "msvc-oauth");
    }

    @Test
    void doesNotWrapEurekaDiscoveryInAnotherInstanceCache() {
        var supplier = loadBalancerClients.getInstance("msvc-products", ServiceInstanceListSupplier.class);
        assertThat(supplier).isNotNull();
        while (supplier instanceof DelegatingServiceInstanceListSupplier delegating) {
            assertThat(supplier).isNotInstanceOf(CachingServiceInstanceListSupplier.class);
            supplier = delegating.getDelegate();
        }
    }

    @Test
    void forwardsGetToFallbackWhenUpstreamExceedsTheTimeout() {
        web.get().uri("/test/forced-timeout").exchange()
                .expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.message").isEqualTo("Products service is temporarily unavailable.");
    }

    @Test
    void reproducesFallbackWithTheOldOneSecondBudgetAndAOnePointThreeSecondResponse() {
        web.get().uri("/test/legacy-one-second").exchange()
                .expectStatus().isEqualTo(503)
                .expectBody().jsonPath("$.message").isEqualTo("Products service is temporarily unavailable.");
    }

    @Test
    void allowsAnUpstreamResponseThatTakesLongerThanTheOldOneSecondLimit() {
        web.mutate().responseTimeout(Duration.ofSeconds(10)).build()
                .get().uri("/test/slow-products").exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.source").isEqualTo("backend");

        var config = factory.getTimeLimiterRegistry().timeLimiter("ProductCircuitBreaker").getTimeLimiterConfig();
        assertThat(config.getTimeoutDuration()).isEqualTo(Duration.ofSeconds(5));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Routes {
        @Bean
        SecurityWebFilterChain regressionSecurity(ServerHttpSecurity http) {
            return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                    .authorizeExchange(exchanges -> exchanges.anyExchange().permitAll()).build();
        }

        @Bean(destroyMethod = "disposeNow")
        DisposableServer slowBackend() {
            return HttpServer.create().host("127.0.0.1").port(0)
                    .route(routes -> routes.get("/slow", (request, response) ->
                            Mono.delay(Duration.ofMillis(1300)).thenEmpty(response
                                    .header("Content-Type", "application/json")
                                    .sendString(Mono.just("{\"source\":\"backend\"}")))))
                    .bindNow();
        }

        @Bean
        RouteLocator regressionRoutes(RouteLocatorBuilder builder, DisposableServer backend) {
            String uri = "http://127.0.0.1:" + backend.port();
            return builder.routes()
                    .route("slow-products", route -> route.path("/test/slow-products")
                            .filters(filters -> filters.setPath("/slow").circuitBreaker(config -> config
                                    .setName("ProductCircuitBreaker").setFallbackUri("forward:/api/v1/fallback/products")))
                            .uri(uri))
                    .route("forced-timeout", route -> route.path("/test/forced-timeout")
                            .filters(filters -> filters.setPath("/slow").circuitBreaker(config -> config
                                    .setName("ForcedTimeout").setFallbackUri("forward:/api/v1/fallback/products")))
                            .uri(uri))
                    .route("legacy-one-second", route -> route.path("/test/legacy-one-second")
                            .filters(filters -> filters.setPath("/slow").circuitBreaker(config -> config
                                    .setName("LegacyOneSecond").setFallbackUri("forward:/api/v1/fallback/products")))
                            .uri(uri))
                    .build();
        }
    }
}
