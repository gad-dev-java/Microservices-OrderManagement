package com.gad.msvc_details_order.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("openapi-local")
public class OpenApiConfiguration {
    @Bean
    OpenAPI businessOpenApi() {
        return new OpenAPI()
                .info(new Info().title("Order Management - Order details API").version("v1")
                        .description("API local de order details. Las operaciones con candado requieren un JWT de OAuth. "
                                + "En Authorize introduce solamente el token; Swagger UI agrega el prefijo Bearer."))
                .components(new Components().addSecuritySchemes("bearerAuth",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP)
                                .scheme("bearer").bearerFormat("JWT")));
    }
}
