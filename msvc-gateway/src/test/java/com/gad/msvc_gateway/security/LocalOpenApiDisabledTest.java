package com.gad.msvc_gateway.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.cloud.config.enabled=false", "eureka.client.enabled=false", "custom.path=/api/v1",
        "springdoc.api-docs.enabled=false", "springdoc.swagger-ui.enabled=false"
})
@ActiveProfiles("openapi-local")
@AutoConfigureWebTestClient
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Import(GatewaySecurityTest.OAuthTestConfiguration.class)
class LocalOpenApiDisabledTest {
    @Autowired private WebTestClient web;
    @Autowired private ApplicationContext context;

    @Test
    void explicitFalseFlagsDisableTheLocalRoutesAndSecurityException() {
        assertThat(context.containsBean("localOpenApiRoutes")).isFalse();
        assertThat(context.containsBean("localOpenApiSecurity")).isFalse();
        for (String path : new String[]{"/swagger-ui.html", "/webjars/swagger-ui/index.html",
                "/v3/api-docs/swagger-config", "/openapi/customer", "/openapi/products",
                "/openapi/orders", "/openapi/details-order"}) {
            web.get().uri(path).accept(MediaType.APPLICATION_JSON).exchange()
                    .expectStatus().isFound().expectHeader()
                    .valueEquals("Location", "/oauth2/authorization/client-gateway-app");
        }
    }
}
