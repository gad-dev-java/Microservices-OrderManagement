package com.gad.msvc_gateway.config;

import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalOpenApiConfigurationTest {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final LocalOpenApiConfiguration configuration = new LocalOpenApiConfiguration(mapper);

    @Test
    void usesTheGatewayOriginAndDocumentsItsPublicAndProtectedOperations() {
        String body = """
                {"openapi":"3.1.0","info":{"title":"Fixture API"},
                 "servers":[{"url":"http://backend.invalid:18031"}],
                 "components":{"schemas":{"Product":{"type":"object"}}},
                 "paths":{
                   "/api/v1/products":{"get":{}},
                   "/api/v1/products/{uuid}":{"get":{}},
                   "/api/v1/customers":{"post":{},"put":{}},
                   "/api/v1/orders/{uuid}":{"get":{},"delete":{}}
                 }}
                """;
        var document = mapper.readTree(configuration.rewriteDocument(body));
        assertThat(document.path("servers").size()).isEqualTo(1);
        assertThat(document.at("/servers/0/url").asString()).isEqualTo("/");
        assertThat(document.at("/security/0/bearerAuth").isArray()).isTrue();
        assertThat(document.at("/components/securitySchemes/bearerAuth/scheme").asString()).isEqualTo("bearer");
        assertThat(document.at("/components/schemas/Product/type").asString()).isEqualTo("object");
        assertThat(document.at("/paths/~1api~1v1~1products/get/security").isEmpty()).isTrue();
        assertThat(document.at("/paths/~1api~1v1~1products~1{uuid}/get/security").isEmpty()).isTrue();
        assertThat(document.at("/paths/~1api~1v1~1customers/post/security").isEmpty()).isTrue();
        assertThat(document.at("/paths/~1api~1v1~1orders~1{uuid}/get").has("security")).isFalse();
    }

    @Test
    void retainsSchemasAndReferencesWhenPublicOperationsAreAbsent() {
        String body = """
                {"openapi":"3.1.0","paths":{"/api/v1/orders":{"post":{
                  "requestBody":{"content":{"application/json":{"schema":{"$ref":"#/components/schemas/Order"}}}}
                }}},"components":{"schemas":{"Order":{"type":"object"}}}}
                """;
        String rewritten = configuration.rewriteDocument(body);
        assertThat(rewritten).contains("#/components/schemas/Order");
        assertThat(mapper.readTree(rewritten).path("paths").size()).isEqualTo(1);
    }

    @Test
    void createsComponentsWhenTheDocumentHasNone() {
        var document = mapper.readTree(configuration.rewriteDocument("{\"openapi\":\"3.1.0\",\"paths\":{}}"));
        assertThat(document.at("/components/securitySchemes/bearerAuth/type").asString()).isEqualTo("http");
    }

    @Test
    void rejectsResponsesThatAreNotOpenApiDocuments() {
        assertThatThrownBy(() -> configuration.rewriteDocument("[]")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> configuration.rewriteDocument("{\"error\":\"disabled\"}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> configuration.rewriteDocument("not json")).isInstanceOf(JacksonException.class);
    }
}
