package com.gad.msvc_products;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class MsvcProductsApplicationTests {
	@Container
	@ServiceConnection
	static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:15");

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void contextLoads() {
	}

	@Test
	void flywayCreatesSchemaAndSeedsProductsWithGeneratedIdsAndUuids() {
		assertThat(jdbcTemplate.queryForObject(
				"SELECT count(*) FROM flyway_schema_history WHERE success AND version IN ('1', '2')",
				Long.class)).isEqualTo(2L);
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM products", Long.class)).isEqualTo(20L);
		assertThat(jdbcTemplate.queryForObject(
				"SELECT count(DISTINCT uuid_product) FROM products WHERE id_product > 0", Long.class))
				.isEqualTo(20L);
	}

}
