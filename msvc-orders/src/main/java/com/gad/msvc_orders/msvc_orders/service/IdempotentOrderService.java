package com.gad.msvc_orders.msvc_orders.service;

import com.gad.msvc_orders.msvc_orders.dto.OrderCreationResult;
import com.gad.msvc_orders.msvc_orders.dto.OrderDTO;
import com.gad.msvc_orders.msvc_orders.repository.OrderIdempotencyRepository;
import com.gad.msvc_orders.msvc_orders.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class IdempotentOrderService {
    private static final Pattern KEY_FORMAT = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private final JwtService jwtService;
    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final OrderIdempotencyRepository idempotencyRepository;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderCreationResult createOrder(String token, String key) {
        if (!KEY_FORMAT.matcher(key).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Idempotency-Key must contain 1-128 characters: letters, digits, '.', '_', ':' or '-'");
        }
        // Authenticate every attempt, including replays; never scope by the raw access token.
        UUID customer = jwtService.getUserUuidFromJwt(token);
        if (!idempotencyRepository.claim(customer, key)) {
            // READ COMMITTED gives this SELECT a new snapshot after the competing INSERT commits.
            return idempotencyRepository.findResult(customer, key);
        }

        OrderDTO order = orderService.createOrder(token);
        orderRepository.flush(); // Make the JPA INSERT visible to the FK on the same JDBC transaction.
        OrderCreationResult result = OrderCreationResult.created(order);
        idempotencyRepository.complete(customer, key, UUID.fromString(order.uuidOrder()), result);
        return result;
    }
}
