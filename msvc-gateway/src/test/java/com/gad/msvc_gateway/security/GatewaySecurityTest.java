package com.gad.msvc_gateway.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ReactiveClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.mockito.Mockito.mock;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.cloud.config.enabled=false", "eureka.client.enabled=false", "custom.path=/api/v1",
        "management.endpoint.health.probes.enabled=true", "management.endpoints.web.exposure.include=health",
        "management.endpoint.health.show-details=never"})
@AutoConfigureWebTestClient
@Import(GatewaySecurityTest.OAuthTestConfiguration.class)
class GatewaySecurityTest {
    @Autowired
    private WebTestClient web;

    @Test
    void livenessIsAvailableWithoutAuthentication() {
        web.get().uri("/actuator/health/liveness").exchange()
                .expectStatus().isOk().expectBody().jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void protectedBusinessEndpointStillRequiresAuthentication() {
        web.get().uri("/api/v1/orders/00000000-0000-0000-0000-000000000001")
                .accept(MediaType.APPLICATION_JSON).exchange().expectStatus().isFound()
                .expectHeader().valueEquals("Location", "/oauth2/authorization/client-gateway-app");
    }

    @Test
    void loginRedirectUsesTheConfiguredPublicAuthorizationEndpoint() {
        web.get().uri("/oauth2/authorization/client-gateway-app").exchange()
                .expectStatus().is3xxRedirection()
                .expectHeader().valueMatches("Location", "https://auth\\.example\\.invalid/oauth2/authorize\\?.*");
    }


    @Test
    void documentationIsNotPublicWithoutTheLocalProfile() {
        for (String path : new String[]{"/swagger-ui.html", "/webjars/swagger-ui/index.html",
                "/v3/api-docs/swagger-config", "/openapi/customer", "/openapi/products",
                "/openapi/orders", "/openapi/details-order"}) {
            web.get().uri(path).accept(MediaType.APPLICATION_JSON).exchange()
                    .expectStatus().isFound().expectHeader()
                    .valueEquals("Location", "/oauth2/authorization/client-gateway-app");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class OAuthTestConfiguration {
        @Bean
        ReactiveJwtDecoder jwtDecoder() {
            return mock(ReactiveJwtDecoder.class);
        }

        @Bean
        ReactiveClientRegistrationRepository registrations() {
            return new InMemoryReactiveClientRegistrationRepository(ClientRegistration
                    .withRegistrationId("client-gateway-app").clientId("test-client").clientSecret("test-secret")
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri("https://api.example.invalid/login/oauth2/code/client-gateway-app")
                    .authorizationUri("https://auth.example.invalid/oauth2/authorize")
                    .tokenUri("https://auth.example.invalid/oauth2/token")
                    .jwkSetUri("https://auth.example.invalid/oauth2/jwks")
                    .userInfoUri("https://auth.example.invalid/userinfo").userNameAttributeName("sub")
                    .scope("openid").build());
        }
    }
}
