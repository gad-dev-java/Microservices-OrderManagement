package com.gad.msvc_details_order.repository;

import com.gad.msvc_details_order.model.OrderDetail;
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
class OrderDetailRepositoryTest {
    @Container
    @ServiceConnection
    static PostgreSQLContainer postgreSQLContainer = new PostgreSQLContainer("postgres:15");

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OrderDetailRepository orderDetailRepository;
    private OrderDetail orderDetail;

    @BeforeEach
    void setUp() {
        orderDetailRepository.deleteAll();

        orderDetail = new OrderDetail();
        orderDetail.setUuidOrder(UUID.randomUUID());
        orderDetail.setUuidProduct(UUID.randomUUID());
        orderDetail.setUuidDetail(UUID.randomUUID());
        orderDetail.setUnitPrice(new BigDecimal("50.00"));
        orderDetail.setAmount(10);

        orderDetailRepository.saveAndFlush(orderDetail);
        entityManager.clear();
    }

    @Test
    void flywayCreatesSchema() {
        assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success", Integer.class));
        assertEquals("uuid", jdbcTemplate.queryForObject(
                "SELECT data_type FROM information_schema.columns WHERE table_name = 'order_details' AND column_name = 'uuid_detail'", String.class));
    }

    @Test
    @DisplayName("Should return orderDetail when uuid exists")
    void findByIdDetail_WhenUuidExists_ReturnsOrderDetail() {
        OrderDetail foundOrderDetail = orderDetailRepository.findByUuidDetail(orderDetail.getUuidDetail()).orElse(null);

        assertNotNull(foundOrderDetail);
        assertEquals(orderDetail.getUuidDetail(), foundOrderDetail.getUuidDetail());
        assertEquals(orderDetail.getUuidOrder(), foundOrderDetail.getUuidOrder());
        assertEquals(orderDetail.getUuidProduct(), foundOrderDetail.getUuidProduct());
        assertEquals(orderDetail.getUnitPrice(), foundOrderDetail.getUnitPrice());
        assertEquals(orderDetail.getAmount(), foundOrderDetail.getAmount());
    }

    @Test
    @DisplayName("Should return null when uuid does not exist")
    void findByIdDetail_WhenUuidDoesNotExist_ReturnsNull() {
        UUID nonExistentUuid = UUID.randomUUID();
        OrderDetail foundOrderDetail = orderDetailRepository.findByUuidDetail(nonExistentUuid).orElse(null);

        assertNull(foundOrderDetail);
    }

    @Test
    void amountAndUnitPriceSurviveUpdate() {
        OrderDetail stored = orderDetailRepository.findByUuidDetail(orderDetail.getUuidDetail()).orElseThrow();
        stored.setAmount(2);
        stored.setUnitPrice(new BigDecimal("1234567890.99"));
        orderDetailRepository.saveAndFlush(stored);
        entityManager.clear();

        OrderDetail updated = orderDetailRepository.findByUuidDetail(orderDetail.getUuidDetail()).orElseThrow();
        assertEquals(2, updated.getAmount());
        assertEquals(new BigDecimal("1234567890.99"), updated.getUnitPrice());
        assertEquals(orderDetail.getUuidOrder(), updated.getUuidOrder());
        assertEquals(orderDetail.getUuidProduct(), updated.getUuidProduct());
    }

    @Test
    void databaseRejectsZeroAmount() {
        OrderDetail stored = orderDetailRepository.findByUuidDetail(orderDetail.getUuidDetail()).orElseThrow();
        stored.setAmount(0);
        assertThrows(DataIntegrityViolationException.class, () -> orderDetailRepository.saveAndFlush(stored));
    }

    @Test
    void databaseRejectsNegativeUnitPrice() {
        OrderDetail stored = orderDetailRepository.findByUuidDetail(orderDetail.getUuidDetail()).orElseThrow();
        stored.setUnitPrice(new BigDecimal("-0.01"));
        assertThrows(DataIntegrityViolationException.class, () -> orderDetailRepository.saveAndFlush(stored));
    }
}