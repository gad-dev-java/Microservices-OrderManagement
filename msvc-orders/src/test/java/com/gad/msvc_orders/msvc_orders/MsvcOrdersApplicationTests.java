package com.gad.msvc_orders.msvc_orders;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class MsvcOrdersApplicationTests {
	@Container
	@ServiceConnection
	static MongoDBContainer mongo =
			new MongoDBContainer("mongo:8.0");

	@Test
	void contextLoads() {
	}

}
