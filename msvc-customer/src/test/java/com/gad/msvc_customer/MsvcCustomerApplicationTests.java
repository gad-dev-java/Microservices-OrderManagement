package com.gad.msvc_customer;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Import;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
@Import(RedisTestConfiguration.class)
class MsvcCustomerApplicationTests {
	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:15");

	@Autowired
	private CacheManager cacheManager;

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

}
