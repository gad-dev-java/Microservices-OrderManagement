package com.gad.config_server;

import org.eclipse.jgit.api.Git;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.cloud.config.environment.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles({"git", "aws"})
class AwsGitConfigurationTests {
    private static final String[] SERVICES = {"eureka-server", "msvc-customer", "msvc-products",
            "msvc-orders", "msvc-details-order", "msvc-oauth", "msvc-gateway"};
    private static final Path REPOSITORY = createRepository();

    @Autowired
    private TestRestTemplate rest;

    @DynamicPropertySource
    static void gitRepository(DynamicPropertyRegistry properties) {
        properties.add("spring.cloud.config.server.git.uri", () -> REPOSITORY.toUri().toString());
        properties.add("spring.cloud.config.server.git.default-label", () -> "master");
    }

    @ParameterizedTest
    @ValueSource(strings = {"eureka-server", "msvc-customer", "msvc-products", "msvc-orders",
            "msvc-details-order", "msvc-oauth", "msvc-gateway"})
    void servesAwsOverridesFromGitWithoutLosingExistingConfiguration(String service) {
        Environment environment = rest.getForObject("/{service}/aws", Environment.class, service);
        assertThat(environment).isNotNull();
        Map<String, Object> effective = new LinkedHashMap<>();
        environment.getPropertySources().forEach(source -> source.getSource()
                .forEach((key, value) -> effective.putIfAbsent(key.toString(), value)));
        assertThat(effective.get("management.endpoints.web.exposure.include")).isEqualTo("health");
        assertThat(effective.get("management.endpoint.health.show-details")).isEqualTo("never");
        assertThat(effective.get("eureka.instance.prefer-ip-address")).isEqualTo(true);
        if (!service.equals("eureka-server")) {
            assertThat(effective.get("eureka.client.service-url.defaultZone")).isEqualTo("${EUREKA_URL}");
        }
        if (!service.equals("eureka-server") && !service.equals("msvc-gateway")) {
            assertThat(effective.get("spring.data.redis.host")).isEqualTo("${REDIS_HOST}");
            assertThat(effective.get("spring.data.redis.ssl.enabled")).isEqualTo(true);
        }
        if (service.equals("msvc-products") || service.equals("msvc-customer")) {
            assertThat(effective.get("spring.datasource.url").toString()).contains("sslmode=verify-full", "${POSTGRES_HOST}");
        }
        if (service.equals("msvc-oauth")) {
            assertThat(effective.get("spring.security.oauth2.authorizationserver.issuer")).isEqualTo("${OAUTH_ISSUER_URI}");
        }
        if (service.equals("msvc-gateway")) {
            assertThat(effective.get("spring.security.oauth2.client.registration.client-gateway-app.redirect-uri")).isEqualTo("${OAUTH_CLIENT_REDIRECT_URI}");
            assertThat(effective.get("spring.cloud.gateway.routes[0].uri")).isEqualTo("lb://msvc-products");
        }
    }

    private static Path createRepository() {
        try {
            Files.createDirectories(Path.of("target"));
            Path directory = Files.createTempDirectory(Path.of("target"), "aws-config-git-").toAbsolutePath();
            for (String service : SERVICES) {
                for (String suffix : new String[]{".yml", "-aws.yml"}) {
                    String name = service + suffix;
                    try (InputStream input = Objects.requireNonNull(AwsGitConfigurationTests.class.getResourceAsStream("/config/" + name))) {
                        Files.copy(input, directory.resolve(name));
                    }
                }
            }
            try (Git git = Git.init().setDirectory(directory.toFile()).setInitialBranch("master").call()) {
                git.add().addFilepattern(".").call();
                git.commit().setAuthor("Configuration test", "test@example.invalid").setMessage("AWS test configuration").call();
            }
            return directory;
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot create the local Git fixture", exception);
        }
    }
}
