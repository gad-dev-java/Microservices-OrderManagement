package com.gad.msvc_gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
@Profile("openapi-local")
@ConditionalOnProperty(name = {"springdoc.api-docs.enabled", "springdoc.swagger-ui.enabled"}, havingValue = "true")
public class LocalOpenApiConfiguration {
    private final ObjectMapper mapper;

    public LocalOpenApiConfiguration(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    @Bean
    @Order(-2)
    SecurityWebFilterChain localOpenApiSecurity(ServerHttpSecurity http) {
        return http.securityMatcher(ServerWebExchangeMatchers.pathMatchers(HttpMethod.GET,
                        "/swagger-ui.html", "/swagger-ui/**", "/webjars/swagger-ui/**",
                        "/v3/api-docs/swagger-config", "/openapi/customer", "/openapi/products",
                        "/openapi/orders", "/openapi/details-order"))
                .authorizeExchange(exchanges -> exchanges.anyExchange().permitAll())
                .build();
    }

    @Bean
    RouteLocator localOpenApiRoutes(RouteLocatorBuilder builder,
            @Value("${local-openapi.customer-uri:lb://msvc-customer}") String customer,
            @Value("${local-openapi.products-uri:lb://msvc-products}") String products,
            @Value("${local-openapi.orders-uri:lb://msvc-orders}") String orders,
            @Value("${local-openapi.details-order-uri:lb://msvc-details-order}") String detailsOrder) {
        var routes = builder.routes();
        Map.of("customer", customer, "products", products, "orders", orders, "details-order", detailsOrder)
                .forEach((name, uri) -> routes.route("openapi-" + name,
                        route -> route.path("/openapi/" + name).and().method(HttpMethod.GET)
                                .filters(filters -> filters.setPath("/v3/api-docs")
                                        .removeRequestHeader(HttpHeaders.IF_NONE_MATCH)
                                        .removeRequestHeader(HttpHeaders.IF_MODIFIED_SINCE)
                                        .removeResponseHeader(HttpHeaders.ETAG)
                                        .setResponseHeader(HttpHeaders.CACHE_CONTROL, "no-store")
                                        .modifyResponseBody(String.class, String.class, this::rewriteResponse))
                                .uri(uri)));
        return routes.build();
    }

    private Mono<String> rewriteResponse(ServerWebExchange exchange, String body) {
        var status = exchange.getResponse().getStatusCode();
        if (body == null || (status != null && !status.is2xxSuccessful())) {
            return Mono.justOrEmpty(body);
        }
        return Mono.fromSupplier(() -> rewriteDocument(body));
    }

    String rewriteDocument(String body) {
        if (!(mapper.readTree(body) instanceof ObjectNode document) || !document.has("openapi")) {
            throw new IllegalArgumentException("El microservicio no devolvio una definicion OpenAPI valida.");
        }
        // Execute operations through this Gateway, using its existing authentication and routes.
        document.set("servers", mapper.valueToTree(List.of(Map.of("url", "/"))));
        document.set("security", mapper.valueToTree(List.of(Map.of("bearerAuth", List.of()))));
        document.withObjectProperty("components").withObjectProperty("securitySchemes")
                .set("bearerAuth", mapper.createObjectNode().put("type", "http")
                        .put("scheme", "bearer").put("bearerFormat", "JWT"));
        // These are the public business operations allowed by SecurityConfig.
        for (String pointer : List.of("/paths/~1api~1v1~1products/get",
                "/paths/~1api~1v1~1products~1{uuid}/get", "/paths/~1api~1v1~1customers/post")) {
            if (document.at(pointer) instanceof ObjectNode operation) {
                operation.set("security", mapper.createArrayNode());
            }
        }
        return mapper.writeValueAsString(document);
    }
}
