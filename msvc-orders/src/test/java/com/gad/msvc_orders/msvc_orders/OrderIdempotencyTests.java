package com.gad.msvc_orders.msvc_orders;

import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIOException;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"eureka.client.enabled=false", "spring.cloud.discovery.enabled=false"})
@ActiveProfiles("test")
@Import(RedisTestConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OrderIdempotencyTests {
    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:15");

    private static final KeyPair KEYS = generateKeys();
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).version(HttpClient.Version.HTTP_1_1).build();

    @DynamicPropertySource
    static void publicKey(DynamicPropertyRegistry properties) {
        properties.add("rsa.key.public-key", () -> Base64.getEncoder().encodeToString(KEYS.getPublic().getEncoded()));
    }

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper mapper;

    @Test
    void simultaneousRequestsCreateExactlyOneOrderAndReturnTheSameResponse() throws Exception {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String token = token(customer);
        int concurrency = 10;
        CountDownLatch ready = new CountDownLatch(concurrency);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> attempts = new ArrayList<>();

        try (var workers = Executors.newFixedThreadPool(concurrency)) {
            for (int i = 0; i < concurrency; i++) {
                attempts.add(workers.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    return post(token, key);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            HttpResponse<String> original = attempts.getFirst().get(30, TimeUnit.SECONDS);
            assertCreated(original);
            for (Future<HttpResponse<String>> attempt : attempts) {
                assertSameResult(original, attempt.get(30, TimeUnit.SECONDS));
            }
        } finally {
            start.countDown();
        }
        assertCounts(customer, 1, 1);
    }

    @Test
    void retryAfterCommittedResponseIsLostReturnsTheOriginalOrder() throws Exception {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String token = token(customer);
        AtomicReference<HttpResponse<String>> committedResponse = new AtomicReference<>();
        // A real HTTP intermediary receives the complete response, then drops its body.
        HttpServer faultProxy = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        faultProxy.createContext("/api/v1/orders", exchange -> {
            try {
                HttpResponse<String> upstream = post(token, key);
                committedResponse.set(upstream);
                exchange.sendResponseHeaders(upstream.statusCode(),
                        upstream.body().getBytes(StandardCharsets.UTF_8).length);
                // Deliberately send zero bytes of the declared body: client sees an IOException.
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IOException(ex);
            } finally {
                exchange.close();
            }
        });
        faultProxy.start();
        try {
            URI proxyUri = URI.create("http://127.0.0.1:" + faultProxy.getAddress().getPort() + "/api/v1/orders");
            HttpRequest request = request(proxyUri, token, key).build();
            assertThatIOException().isThrownBy(() -> CLIENT.send(request, HttpResponse.BodyHandlers.ofString()));
            assertThat(committedResponse.get()).isNotNull();
            assertCreated(committedResponse.get());
            assertCounts(customer, 1, 1); // First attempt committed despite the transport failure.

            // A new valid access token for the same customer must still recover the same result.
            assertSameResult(committedResponse.get(), post(token(customer), key));
            assertCounts(customer, 1, 1);
        } finally {
            faultProxy.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedTransactionRollsBackBothReservationAndOrderAndAllowsRetry(boolean failSavingResponse) throws Exception {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String token = token(customer);
        // Exercise failures on both sides: JPA order INSERT and JDBC response UPDATE after flush.
        String table = failSavingResponse ? "order_creation_requests" : "orders";
        String condition = failSavingResponse
                ? "customer_uuid <> '" + customer + "' OR response_json IS NULL"
                : "uuid_customer <> '" + customer + "'";
        jdbc.execute("ALTER TABLE " + table + " ADD CONSTRAINT test_reject_creation CHECK (" + condition + ")");
        try {
            assertThat(post(token, key).statusCode()).isEqualTo(500);
            assertCounts(customer, 0, 0);
        } finally {
            jdbc.execute("ALTER TABLE " + table + " DROP CONSTRAINT test_reject_creation");
        }
        assertCreated(post(token, key));
        assertCounts(customer, 1, 1);
    }

    @Test
    void replayKeepsTheOriginalSnapshotWhenTheOrderWasChangedLater() throws Exception {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        String token = token(customer);
        HttpResponse<String> original = post(token, key);
        assertCreated(original);
        UUID order = UUID.fromString(json(original).path("data").path("uuid_order").asString());
        jdbc.update("UPDATE orders SET status = 'DELIVERED', total_price = 45.50 WHERE uuid_order = ?", order);

        HttpResponse<String> replay = post(token, key);
        assertSameResult(original, replay);
        assertThat(json(replay).path("data").path("status_order").asString()).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE uuid_order = ?", String.class, order))
                .isEqualTo("DELIVERED");
        assertCounts(customer, 1, 1);
    }

    @Test
    void sameKeyIsIsolatedBetweenAuthenticatedCustomers() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        JsonNode firstOrder = json(post(token(first), key)).path("data");
        JsonNode secondOrder = json(post(token(second), key)).path("data");
        assertThat(firstOrder.path("uuid_customer").asString()).isEqualTo(first.toString());
        assertThat(secondOrder.path("uuid_customer").asString()).isEqualTo(second.toString());
        assertThat(firstOrder.path("uuid_order")).isNotEqualTo(secondOrder.path("uuid_order"));
        assertCounts(first, 1, 1);
        assertCounts(second, 1, 1);
    }

    @Test
    void differentKeysCreateDifferentOrdersAndAreCaseSensitive() throws Exception {
        UUID customer = UUID.randomUUID();
        String token = token(customer);
        HttpResponse<String> first = post(token, "Purchase:A");
        HttpResponse<String> second = post(token, "Purchase:a");
        assertCreated(first);
        assertCreated(second);
        assertThat(json(first).path("data").path("uuid_order"))
                .isNotEqualTo(json(second).path("data").path("uuid_order"));
        assertCounts(customer, 2, 2);
    }

    @Test
    void requestsWithoutAKeyKeepTheExistingNonIdempotentContract() throws Exception {
        UUID customer = UUID.randomUUID();
        String token = token(customer);
        assertCreated(post(token, null));
        assertCreated(post(token, null));
        assertCounts(customer, 2, 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "contains spaces", "first,second", "a/b",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void invalidKeysAreRejectedBeforeCreatingAnOrder(String key) throws Exception {
        UUID customer = UUID.randomUUID();
        assertThat(post(token(customer), key).statusCode()).isEqualTo(400);
        assertCounts(customer, 0, 0);
    }

    @Test
    void duplicateKeyHeadersAreRejected() throws Exception {
        UUID customer = UUID.randomUUID();
        HttpRequest request = request(endpoint(), token(customer), "one").header("Idempotency-Key", "two").build();
        assertThat(CLIENT.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(400);
        assertCounts(customer, 0, 0);
    }

    @Test
    void anInvalidTokenCannotReplayAnExistingResponse() throws Exception {
        UUID customer = UUID.randomUUID();
        String key = UUID.randomUUID().toString();
        assertCreated(post(token(customer), key));
        assertThat(post("Bearer invalid", key).statusCode()).isEqualTo(401);
        assertCounts(customer, 1, 1);
    }

    private URI endpoint() {
        return URI.create("http://127.0.0.1:" + port + "/api/v1/orders");
    }

    private HttpRequest.Builder request(URI uri, String token, String key) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(REQUEST_TIMEOUT)
                .header("Authorization", token).POST(HttpRequest.BodyPublishers.noBody());
        if (key != null) {
            builder.header("Idempotency-Key", key);
        }
        return builder;
    }

    private HttpResponse<String> post(String token, String key) throws IOException, InterruptedException {
        return CLIENT.send(request(endpoint(), token, key).build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode json(HttpResponse<String> response) {
        return mapper.readTree(response.body());
    }

    private void assertCreated(HttpResponse<String> response) {
        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(json(response).path("status").asInt()).isEqualTo(201);
        assertThat(json(response).path("data").path("uuid_order").asString()).isNotBlank();
        assertThat(response.headers().firstValue("Location")).isPresent();
    }

    private void assertSameResult(HttpResponse<String> original, HttpResponse<String> replay) {
        assertThat(replay.statusCode()).isEqualTo(original.statusCode());
        assertThat(replay.headers().firstValue("Location")).isEqualTo(original.headers().firstValue("Location"));
        assertThat(json(replay)).isEqualTo(json(original)); // Includes the original envelope timestamp.
    }

    private void assertCounts(UUID customer, long orders, long requests) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders WHERE uuid_customer = ?", Long.class, customer))
                .isEqualTo(orders);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_creation_requests WHERE customer_uuid = ?", Long.class, customer))
                .isEqualTo(requests);
    }

    private String token(UUID customer) {
        return "Bearer " + Jwts.builder().subject(customer.toString()).claim("uuid_customer", customer.toString())
                .id(UUID.randomUUID().toString()).expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(KEYS.getPrivate()).compact();
    }

    private static KeyPair generateKeys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }
}
