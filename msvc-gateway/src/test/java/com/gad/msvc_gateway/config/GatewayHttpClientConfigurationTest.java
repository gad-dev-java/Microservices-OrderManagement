package com.gad.msvc_gateway.config;

import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GatewayHttpClientConfigurationTest {
    @Test
    void waitsForClientInitializationAndRetainsTheConfiguredClient() {
        HttpClient configuredClient = mock(HttpClient.class);
        AtomicBoolean initialized = new AtomicBoolean();
        when(configuredClient.warmup()).thenReturn(Mono.fromRunnable(() -> initialized.set(true)));

        HttpClient actual = new GatewayHttpClientConfiguration()
                .initializeHttpClientBeforeTraffic().customize(configuredClient);

        assertThat(initialized).isTrue();
        assertThat(actual).isSameAs(configuredClient);
    }

    @Test
    void propagatesInitializationFailureInsteadOfAcceptingTrafficWithAnUninitializedClient() {
        HttpClient configuredClient = mock(HttpClient.class);
        IllegalStateException failure = new IllegalStateException("HTTP resources unavailable");
        when(configuredClient.warmup()).thenReturn(Mono.error(failure));

        assertThatThrownBy(() -> new GatewayHttpClientConfiguration()
                .initializeHttpClientBeforeTraffic().customize(configuredClient))
                .isSameAs(failure);
    }
}
