package com.gad.msvc_products.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.net.ConnectException;

import static org.assertj.core.api.Assertions.assertThat;

class AwsConfigImportTest {
    @Test
    void awsProfileStopsStartupWhenConfigServerIsUnavailable() {
        new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("spring.profiles.active=aws", "CONFIG_SERVER_URL=http://127.0.0.1:9",
                        "spring.cloud.config.request-connect-timeout=200", "spring.cloud.config.request-read-timeout=200")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(ConnectException.class);
                });
    }
}
