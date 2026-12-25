package com.gad.msvc_details_order;

import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.springframework.cache.Cache;
import org.springframework.data.redis.core.StringRedisTemplate;
import java.time.Duration;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Import(RedisTestConfiguration.class)
class MsvcDetailsOrderApplicationTests {
    @Autowired
    private MockMvc mvc;

	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres =
			new PostgreSQLContainer("postgres:15");

	@Autowired
	private CacheManager cacheManager;

	@Autowired
	private StringRedisTemplate redisTemplate;

	@Test
	void redisCacheStoresAndRetrievesValues() {
		Cache cache = cacheManager.getCache("testcontainers-smoke");
		assertThat(cache).isNotNull();
		try {
			cache.put("connection-check", "ok");
			assertThat(cache.get("connection-check", String.class)).isEqualTo("ok");
		} finally {
			cache.evict("connection-check");
		}
	}

	@Test
	void contextLoads() {
	}


    @Test
    void postgresCacheDoesNotReadLegacyMongoEntries() {
        String legacyKey = "msvc-details-order::v2::migration-regression::order-id";
        String currentKey = "msvc-details-order::v3::migration-regression::order-id";
        Cache cache = cacheManager.getCache("migration-regression");
        assertThat(cache).isNotNull();
        redisTemplate.opsForValue().set(legacyKey, "\"stale-mongo-value\"", Duration.ofMinutes(1));
        try {
            assertThat(cache.get("order-id")).isNull();
            cache.put("order-id", "postgres-value");
            assertThat(cache.get("order-id", String.class)).isEqualTo("postgres-value");
            assertThat(redisTemplate.hasKey(currentKey)).isTrue();
            assertThat(redisTemplate.hasKey(legacyKey)).isTrue();
        } finally {
            cache.evict("order-id");
            redisTemplate.delete(legacyKey);
        }
    }

    @Test
    void documentationIsDisabledWithoutTheLocalProfile() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
        mvc.perform(get("/v3/api-docs.yaml")).andExpect(status().isNotFound());
        mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isNotFound());
        mvc.perform(get("/swagger-ui.html")).andExpect(status().isNotFound());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
    }
}
