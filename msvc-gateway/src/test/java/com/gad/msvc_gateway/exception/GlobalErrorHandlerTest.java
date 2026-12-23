package com.gad.msvc_gateway.exception;

import com.gad.msvc_gateway.dto.ErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.test.StepVerifier;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GlobalErrorHandlerTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().findAndAddModules().build();

    @Test
    void writesBadGatewayJsonWithTheOriginalErrorAndFormattedTimestamp() {
        var handler = new GlobalErrorHandler(objectMapper);
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/products"));
        var failure = new IllegalStateException("Conexión interrumpida con \"products\"");
        LocalDateTime before = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);

        StepVerifier.create(handler.handle(exchange, failure)).verifyComplete();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(exchange.getResponse().getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        String json = exchange.getResponse().getBodyAsString().block(Duration.ofSeconds(2));
        ErrorResponse body = objectMapper.readValue(json, ErrorResponse.class);
        assertThat(body.status()).isEqualTo(502);
        assertThat(body.message()).isEqualTo("Service Unavailable");
        assertThat(body.error()).isEqualTo(failure.getMessage());
        assertThat(body.timestamp()).isBetween(before, LocalDateTime.now());
        assertThat(json).containsPattern("\"timestamp\":\"\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\"");
    }

    @Test
    void writesBadGatewayJsonWhenTheExceptionHasNoMessage() {
        var handler = new GlobalErrorHandler(objectMapper);
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/orders"));

        StepVerifier.create(handler.handle(exchange, new IllegalStateException())).verifyComplete();

        assertThat(exchange.getResponse().getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        String json = exchange.getResponse().getBodyAsString().block(Duration.ofSeconds(2));
        ErrorResponse body = objectMapper.readValue(json, ErrorResponse.class);
        assertThat(body.error()).isNull();
        assertThat(body.status()).isEqualTo(502);
    }

    @Test
    void propagatesSerializationFailureWithoutCommittingAPartialResponse() {
        ObjectMapper failingMapper = mock(ObjectMapper.class);
        JacksonException serializationFailure = mock(JacksonException.class);
        when(failingMapper.writeValueAsString(any(ErrorResponse.class))).thenThrow(serializationFailure);
        var handler = new GlobalErrorHandler(failingMapper);
        var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/products"));

        StepVerifier.create(handler.handle(exchange, new IllegalStateException("Service unavailable")))
                .expectErrorSatisfies(error -> assertThat(error).isSameAs(serializationFailure))
                .verify();

        assertThat(exchange.getResponse().isCommitted()).isFalse();
    }
}
