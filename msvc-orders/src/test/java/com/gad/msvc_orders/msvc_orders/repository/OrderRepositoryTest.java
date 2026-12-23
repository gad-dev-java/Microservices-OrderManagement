package com.gad.msvc_orders.msvc_orders.repository;

import com.gad.msvc_orders.msvc_orders.enums.OrderStatusEnum;
import com.gad.msvc_orders.msvc_orders.model.Order;
import com.gad.msvc_orders.msvc_orders.utils.UtilsMethods;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.ActiveProfiles;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class OrderRepositoryTest {
    @Container
    @ServiceConnection
    static PostgreSQLContainer postgreSQLContainer = new PostgreSQLContainer("postgres:15");

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OrderRepository orderRepository;
    private Order order;

    @Test
    void flywayCreatesSchema() {
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class));
        assertEquals("uuid", jdbcTemplate.queryForObject(
                "SELECT data_type FROM information_schema.columns WHERE table_name = 'orders' AND column_name = 'uuid_order'", String.class));
    }

    @BeforeEach
    void setUp() {
        orderRepository.deleteAll();

        order = new Order();
        order.setUuid(UUID.randomUUID());
        order.setUuidCustomer(UUID.randomUUID());
        order.setOrderDate(UtilsMethods.dateTimeNowFormatted());
        order.setStatus(OrderStatusEnum.PENDING);
        order.setTotalPrice(new BigDecimal("100.00"));

        orderRepository.saveAndFlush(order);
        entityManager.clear();
    }

    @Test
    @DisplayName("Should return order when uuid exists")
    void findOrderByUuid_WhenUuidExists_ReturnOrder() {
        Order foundOrder = orderRepository.findOrderByUuid(order.getUuid()).orElse(null);

        assertNotNull(foundOrder);
        assertEquals(order.getUuid(), foundOrder.getUuid());
        assertEquals(order.getUuidCustomer(), foundOrder.getUuidCustomer());
        assertEquals(order.getStatus(), foundOrder.getStatus());
        assertEquals(order.getTotalPrice(), foundOrder.getTotalPrice());
        assertEquals(order.getOrderDate(), foundOrder.getOrderDate());
    }

    @Test
    @DisplayName("Should return null when uuid does not exist")
    void findOrderByUuid_WhenUuidDoesNotExist_ReturnNull() {
        UUID nonExistingUuid = UUID.randomUUID();
        Order foundOrder = orderRepository.findOrderByUuid(nonExistingUuid).orElse(null);

        assertNull(foundOrder);
    }

    @Test
    void statusAndTotalPriceSurviveUpdate() {
        Order stored = orderRepository.findOrderByUuid(order.getUuid()).orElseThrow();
        stored.setStatus(OrderStatusEnum.CANCELED);
        stored.setTotalPrice(new BigDecimal("1234567890.99"));
        orderRepository.saveAndFlush(stored);
        entityManager.clear();

        Order updated = orderRepository.findOrderByUuid(order.getUuid()).orElseThrow();
        assertEquals(OrderStatusEnum.CANCELED, updated.getStatus());
        assertEquals(new BigDecimal("1234567890.99"), updated.getTotalPrice());
        assertEquals(order.getOrderDate(), updated.getOrderDate());
        assertEquals("CANCELED", jdbcTemplate.queryForObject(
                "SELECT status FROM orders WHERE uuid_order = ?", String.class, order.getUuid()));
    }

    @Test
    void databaseRejectsNegativeTotalPrice() {
        Order stored = orderRepository.findOrderByUuid(order.getUuid()).orElseThrow();
        stored.setTotalPrice(new BigDecimal("-0.01"));
        assertThrows(DataIntegrityViolationException.class, () -> orderRepository.saveAndFlush(stored));
    }
}