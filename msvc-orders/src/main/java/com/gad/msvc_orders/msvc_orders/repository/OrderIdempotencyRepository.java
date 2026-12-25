package com.gad.msvc_orders.msvc_orders.repository;

import com.gad.msvc_orders.msvc_orders.dto.OrderCreationResult;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class OrderIdempotencyRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public boolean claim(UUID customer, String key) {
        // A concurrent INSERT waits for the first transaction to commit or roll back.
        return jdbc.update("""
                INSERT INTO order_creation_requests (customer_uuid, idempotency_key)
                VALUES (?, ?) ON CONFLICT (customer_uuid, idempotency_key) DO NOTHING
                """, customer, key) == 1;
    }

    public OrderCreationResult findResult(UUID customer, String key) {
        String json = jdbc.queryForObject("""
                SELECT response_json FROM order_creation_requests
                WHERE customer_uuid = ? AND idempotency_key = ?
                """, String.class, customer, key);
        return objectMapper.readValue(json, OrderCreationResult.class);
    }

    public void complete(UUID customer, String key, UUID order, OrderCreationResult result) {
        jdbc.update("""
                UPDATE order_creation_requests SET order_uuid = ?, response_json = ?
                WHERE customer_uuid = ? AND idempotency_key = ?
                """, order, objectMapper.writeValueAsString(result), customer, key);
    }
}
