package com.gad.msvc_gateway.controller;

import com.gad.msvc_gateway.dto.DataResponse;
import com.gad.msvc_gateway.utils.FormatterDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ServerWebExchange;

import java.util.Map;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR;
import static org.springframework.web.bind.annotation.RequestMethod.DELETE;
import static org.springframework.web.bind.annotation.RequestMethod.GET;
import static org.springframework.web.bind.annotation.RequestMethod.POST;
import static org.springframework.web.bind.annotation.RequestMethod.PUT;

@RestController
@RequestMapping("/api/v1/fallback")
public class GatewayFallbackController {
    private static final Logger log = LoggerFactory.getLogger(GatewayFallbackController.class);
    private static final String FALLBACK_ERROR_KEY = "error";
    private static final String FALLBACK_MESSAGE_VALUE = "Fallback triggered at gateway";

    // A forward to fallback preserves the original HTTP method.
    @RequestMapping(value = "/oauth", method = {GET, POST})
    public ResponseEntity<DataResponse> oauthFallback(ServerWebExchange exchange) {
        return unavailable("oauth", "OAuth service is temporarily unavailable.", exchange);
    }

    @RequestMapping(value = "/orders", method = {GET, POST, PUT, DELETE})
    public ResponseEntity<DataResponse> ordersFallback(ServerWebExchange exchange) {
        return unavailable("orders", "Orders service is temporarily unavailable.", exchange);
    }

    @RequestMapping(value = "/order-details", method = {GET, POST})
    public ResponseEntity<DataResponse> orderDetailsFallback(ServerWebExchange exchange) {
        return unavailable("order-details", "Order Details service is temporarily unavailable.", exchange);
    }

    @RequestMapping(value = "/products", method = {GET, POST})
    public ResponseEntity<DataResponse> productsFallback(ServerWebExchange exchange) {
        return unavailable("products", "Products service is temporarily unavailable.", exchange);
    }

    @RequestMapping(value = "/customers", method = {GET, POST, PUT})
    public ResponseEntity<DataResponse> customersFallback(ServerWebExchange exchange) {
        return unavailable("customers", "Customers service is temporarily unavailable.", exchange);
    }

    private ResponseEntity<DataResponse> unavailable(String service, String message, ServerWebExchange exchange) {
        Throwable failure = exchange.getAttribute(CIRCUITBREAKER_EXECUTION_EXCEPTION_ATTR);
        if (failure != null) {
            // Record the exception type, without query strings, tokens or upstream error messages.
            log.warn("Gateway fallback: service={}, method={}, cause={}", service,
                    exchange.getRequest().getMethod(), NestedExceptionUtils.getMostSpecificCause(failure).getClass().getSimpleName());
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new DataResponse(HttpStatus.SERVICE_UNAVAILABLE.value(), message, null,
                        FormatterDateTime.dateTimeNowFormatted(),
                        Map.of(FALLBACK_ERROR_KEY, FALLBACK_MESSAGE_VALUE)));
    }
}
