package com.gad.msvc_products.config;

import com.gad.msvc_products.dto.ProductDTO;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.jedis.JedisConnectionFactory;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class RedisConfigurationTest {
    @Test
    void jackson3SerializerPreservesCachedProductTypeUuidAndPrice() {
        runner.run(context -> {
            var serializer = context.getBean(GenericJacksonJsonRedisSerializer.class);
            var product = new ProductDTO(UUID.randomUUID(), "Test product", new BigDecimal("19.95"), 3);

            assertThat(serializer.deserialize(serializer.serialize(product))).isEqualTo(product);
        });
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataRedisAutoConfiguration.class))
            .withUserConfiguration(RedisConfig.class)
            .withPropertyValues("spring.application.name=msvc-products", "spring.data.redis.client-type=jedis");

    @Test
    void appliesTlsCredentialsAndTimeoutsToTheAutoConfiguredClient() {
        runner.withPropertyValues(
                "spring.data.redis.host=redis.example.invalid",
                "spring.data.redis.port=6379",
                "spring.data.redis.username=default",
                "spring.data.redis.password=test-only-password",
                "spring.data.redis.ssl.enabled=true",
                "spring.data.redis.connect-timeout=3s",
                "spring.data.redis.timeout=5s")
                .run(context -> {
                    assertThat(context).hasSingleBean(JedisConnectionFactory.class);
                    JedisConnectionFactory factory = context.getBean(JedisConnectionFactory.class);
                    assertThat(factory.getStandaloneConfiguration().getHostName()).isEqualTo("redis.example.invalid");
                    assertThat(factory.getStandaloneConfiguration().getUsername()).isEqualTo("default");
                    assertThat(factory.getStandaloneConfiguration().getPassword().get()).isEqualTo("test-only-password".toCharArray());
                    assertThat(factory.getClientConfiguration().isUseSsl()).isTrue();
                    assertThat(factory.getClientConfiguration().getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(factory.getClientConfiguration().getReadTimeout()).isEqualTo(Duration.ofSeconds(5));
                });
    }

    @Test
    void localClientWorksWithoutTlsOrCredentialsAndKeepsTenMinuteCacheTtl() {
        runner.run(context -> {
            JedisConnectionFactory factory = context.getBean(JedisConnectionFactory.class);
            assertThat(factory.getClientConfiguration().isUseSsl()).isFalse();
            assertThat(factory.getStandaloneConfiguration().getPassword().isPresent()).isFalse();
            RedisCache cache = (RedisCache) context.getBean(RedisCacheManager.class).getCache("shared-name");
            assertThat(cache.getCacheConfiguration().getTtlFunction().getTimeToLive("key", "value"))
                    .isEqualTo(Duration.ofMinutes(10));
            assertThat(cache.getCacheConfiguration().getKeyPrefixFor("shared-name")).isEqualTo("msvc-products::v2::shared-name::");
        });
    }

    @Test
    void sameCacheNameIsIsolatedAcrossMicroservices() {
        runner.withPropertyValues("spring.application.name=another-service").run(context -> {
            RedisCache cache = (RedisCache) context.getBean(RedisCacheManager.class).getCache("shared-name");
            assertThat(cache.getCacheConfiguration().getKeyPrefixFor("shared-name")).isEqualTo("another-service::v2::shared-name::");
        });
    }
}
