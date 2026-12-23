package com.gad.msvc_oauth;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Import;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {"management.endpoint.health.probes.enabled=true", "management.endpoint.health.show-details=never"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(RedisTestConfiguration.class)
class MsvcOauthApplicationTests {

	@Autowired
	private MockMvc mvc;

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

	@Test
	void loadBalancerCanCheckLivenessWithoutLoggingIn() throws Exception {
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/actuator/health/liveness"))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status").value("UP"));
	}

}
