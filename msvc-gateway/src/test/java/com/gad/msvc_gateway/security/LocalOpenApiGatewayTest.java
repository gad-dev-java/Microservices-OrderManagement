package com.gad.msvc_gateway.security;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.cloud.config.enabled=false", "eureka.client.enabled=false", "custom.path=/api/v1"
})
@ActiveProfiles("openapi-local")
@AutoConfigureWebTestClient
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import({GatewaySecurityTest.OAuthTestConfiguration.class, LocalOpenApiGatewayTest.BusinessRoute.class})
class LocalOpenApiGatewayTest {
    private static final String DOCUMENT = """
            {"openapi":"3.1.0","info":{"title":"Fixture API","version":"v1"},
             "servers":[{"url":"http://backend.invalid:18031"}],
             "paths":{"/api/v1/products":{"get":{"responses":{"200":{"description":"OK"}}}}},
             "components":{"schemas":{"Product":{"type":"object"}}}}
            """;
    private static final AtomicReference<String> body = new AtomicReference<>(DOCUMENT);
    private static final AtomicReference<Integer> status = new AtomicReference<>(200);
    private static final DisposableServer backend = HttpServer.create().host("127.0.0.1").port(0)
            .route(routes -> routes
                    .get("/v3/api-docs", (request, response) -> response.status(status.get())
                            .header("Content-Type", "application/json").header("ETag", "backend-etag")
                            .sendString(Mono.just(body.get())))
                    .get("/api/v1/products", (request, response) -> response
                            .header("Content-Type", "application/json")
                            .sendString(Mono.just("{\"source\":\"business-backend\"}"))))
            .bindNow();

    @Autowired private WebTestClient web;

    @DynamicPropertySource
    static void backendUris(DynamicPropertyRegistry registry) {
        for (String service : new String[]{"customer", "products", "orders", "details-order"}) {
            registry.add("local-openapi." + service + "-uri", () -> "http://127.0.0.1:" + backend.port());
        }
    }

    @BeforeEach
    void resetBackend() {
        body.set(DOCUMENT);
        status.set(200);
    }

    @AfterAll
    static void stopBackend() {
        backend.disposeNow();
    }

    @Test
    void servesSwaggerUiAndAssetsWithoutAuthentication() {
        var result = web.get().uri("/swagger-ui.html").exchange()
                .expectStatus().is3xxRedirection().returnResult(Void.class);
        String location = result.getResponseHeaders().getFirst("Location");
        assertThat(location).isNotNull();
        web.get().uri(location).exchange().expectStatus().isOk()
                .expectBody(String.class).value(html -> assertThat(html).contains("Swagger UI"));
        web.get().uri("/webjars/swagger-ui/swagger-ui.css").exchange().expectStatus().isOk();
    }

    @Test
    void configuresExactlyTheFourBusinessDefinitions() {
        web.get().uri("/v3/api-docs/swagger-config").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.urls.length()").isEqualTo(4)
                .jsonPath("$.urls[*].name").value(containsInAnyOrder("Customer", "Products", "Orders", "Details Order"))
                .jsonPath("$.urls[*].url").value(containsInAnyOrder(
                        "/openapi/customer", "/openapi/products", "/openapi/orders", "/openapi/details-order"))
                .jsonPath("$['urls.primaryName']").isEqualTo("Products")
                .jsonPath("$.persistAuthorization").isEqualTo(false);
    }

    @Test
    void proxiesAllFourDefinitionsAndExecutesThroughTheGateway() {
        for (String service : new String[]{"customer", "products", "orders", "details-order"}) {
            web.get().uri("/openapi/" + service).exchange().expectStatus().isOk()
                    .expectHeader().doesNotExist("ETag")
                    .expectHeader().valueEquals("Cache-Control", "no-store")
                    .expectBody().jsonPath("$.info.title").isEqualTo("Fixture API")
                    .jsonPath("$.servers[0].url").isEqualTo("/")
                    .jsonPath("$.components.schemas.Product.type").isEqualTo("object");
        }
        web.get().uri("/api/v1/products").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.source").isEqualTo("business-backend");
    }

    @Test
    void preservesAnUpstreamErrorInsteadOfPresentingItAsADefinition() {
        status.set(404);
        body.set("{\"error\":\"documentation disabled\"}");
        web.get().uri("/openapi/products").exchange().expectStatus().isNotFound()
                .expectBody().jsonPath("$.error").isEqualTo("documentation disabled")
                .jsonPath("$.servers").doesNotExist();
    }

    @Test
    void preservesAnEmptyUpstreamBody() {
        body.set("");
        web.get().uri("/openapi/products").exchange().expectStatus().isOk().expectBody().isEmpty();
    }

    @Test
    void returnsBadGatewayForAnInvalidDefinition() {
        body.set("{\"error\":\"not OpenAPI\"}");
        web.get().uri("/openapi/products").exchange().expectStatus().isEqualTo(502);
    }

    @Test
    void keepsBusinessAndOtherEndpointsProtected() {
        for (String path : new String[]{"/api/v1/orders/00000000-0000-0000-0000-000000000001",
                "/actuator/env", "/openapi/oauth", "/v3/api-docs"}) {
            web.get().uri(path).accept(MediaType.APPLICATION_JSON).exchange()
                    .expectStatus().isFound().expectHeader()
                    .valueEquals("Location", "/oauth2/authorization/client-gateway-app");
        }
        web.post().uri("/openapi/products").accept(MediaType.APPLICATION_JSON).exchange()
                .expectStatus().isFound();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class BusinessRoute {
        @Bean
        RouteLocator fixtureBusinessRoute(RouteLocatorBuilder builder) {
            return builder.routes().route("fixture-products", route -> route.path("/api/v1/products")
                    .uri("http://127.0.0.1:" + backend.port())).build();
        }
    }
}
