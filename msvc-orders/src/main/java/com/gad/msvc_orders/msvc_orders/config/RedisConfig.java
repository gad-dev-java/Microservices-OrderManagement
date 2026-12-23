package com.gad.msvc_orders.msvc_orders.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

import java.time.Duration;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import org.springframework.cache.support.NullValue;

@Configuration
@EnableCaching
public class RedisConfig {


    @Value("${spring.application.name}")
    private String applicationName;

    @Bean
    public GenericJacksonJsonRedisSerializer cacheValueSerializer() {
        var validator = BasicPolymorphicTypeValidator.builder()
                .allowIfSubType("com.gad.msvc_orders.msvc_orders.dto.")
                .allowIfSubType("com.gad.msvc_orders.msvc_orders.model.")
                .allowIfSubType("java.util.")
                .allowIfSubType("java.math.")
                .allowIfSubType("java.time.")
                .allowIfSubType(NullValue.class)
                .build();
        return GenericJacksonJsonRedisSerializer.builder()
                .enableDefaultTyping(validator)
                .enableSpringCacheNullValueSupport()
                .build();
    }

    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory redisConnectionFactory,
                                        GenericJacksonJsonRedisSerializer cacheValueSerializer) {
        RedisCacheConfiguration config = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(10))
                .computePrefixWith(cacheName -> applicationName + "::v2::" + cacheName + "::")
                .serializeValuesWith(RedisSerializationContext.SerializationPair
                        .fromSerializer(cacheValueSerializer));
        return RedisCacheManager.builder(redisConnectionFactory).cacheDefaults(config).build();
    }
}
