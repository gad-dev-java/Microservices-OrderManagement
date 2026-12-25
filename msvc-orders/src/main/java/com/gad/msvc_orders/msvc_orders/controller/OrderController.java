package com.gad.msvc_orders.msvc_orders.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import com.gad.msvc_orders.msvc_orders.dto.DataResponse;
import com.gad.msvc_orders.msvc_orders.dto.OrderCreationResult;
import com.gad.msvc_orders.msvc_orders.service.IdempotentOrderService;
import com.gad.msvc_orders.msvc_orders.dto.OrderDTO;
import com.gad.msvc_orders.msvc_orders.service.OrderService;
import com.gad.msvc_orders.msvc_orders.utils.Enums;
import com.gad.msvc_orders.msvc_orders.utils.UtilsMethods;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.Map;

import static org.springframework.http.HttpStatus.*;

@Slf4j
@RequestMapping("api/v1/orders")
@Tag(name = "Orders", description = "Operaciones de orders")
@RestController
@RequiredArgsConstructor
@Validated
public class OrderController {
    private final OrderService orderService;
    private final IdempotentOrderService idempotentOrderService;

    @PostMapping
    @Operation(summary = "Crear un pedido para el cliente autenticado", description = "Extrae el cliente del JWT. Con Idempotency-Key reutiliza la respuesta original de creación para ese cliente; sin la cabecera crea un pedido nuevo. Este POST no recibe cuerpo.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Pedido creado"),
            @ApiResponse(responseCode = "400", description = "Solicitud invalida"),
            @ApiResponse(responseCode = "401", description = "JWT no valido")
    })
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<DataResponse> createOrder(
            @Parameter(hidden = true) @RequestHeader("Authorization") String bearerToken,
            @Parameter(description = "Clave por intención de creación, sensible a mayúsculas. Reutilizar en reintentos. De 1 a 128 letras, dígitos o . _ : -", example = "550e8400-e29b-41d4-a716-446655440000")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        if (idempotencyKey != null) {
            OrderCreationResult result = idempotentOrderService.createOrder(bearerToken, idempotencyKey);
            return ResponseEntity.status(result.status())
                    .location(URI.create(result.location())).body(result.body());
        }
        OrderDTO orderDTO = orderService.createOrder(bearerToken);
        URI location = URI.create("api/v1/orders/" + orderDTO.uuidOrder());

        return ResponseEntity.created(location)
                .body(new DataResponse(
                        CREATED.value(),
                        "Order created",
                        orderDTO,
                        UtilsMethods.dateTimeNowFormatted(),
                        null
                ));
    }

    @GetMapping("/{uuid}")
    @Operation(summary = "Consultar un pedido", description = "Obtiene un pedido mediante su UUID.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Pedido encontrado"),
            @ApiResponse(responseCode = "400", description = "UUID invalido"),
            @ApiResponse(responseCode = "404", description = "Pedido no encontrado")
    })
    public ResponseEntity<DataResponse> getOrderByUuid(@PathVariable @Pattern(regexp = Enums.PATTERN_REGEX, message = "Invalid UUID format")
                                                     @NotBlank(message = "Customer UUID cannot be empty") String uuid) {
        return ResponseEntity.ok()
                .body(new DataResponse(
                        OK.value(),
                        "Order found",
                        orderService.findByUuid(uuid),
                        UtilsMethods.dateTimeNowFormatted(),
                        null
                ));
    }

    @CircuitBreaker(name = "updateOrderCircuitBreaker", fallbackMethod = "updateOrderFallback")
    @Retry(name = "updateOrderRetry",  fallbackMethod = "updateOrderFallback")
    @PutMapping
    @Operation(summary = "Actualizar el total de un pedido", description = "Asocia un detalle existente y recalcula el total del pedido.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Pedido actualizado"),
            @ApiResponse(responseCode = "400", description = "UUID invalido"),
            @ApiResponse(responseCode = "404", description = "Recurso no encontrado"),
            @ApiResponse(responseCode = "503", description = "Servicio temporalmente no disponible")
    })
    public ResponseEntity<DataResponse> updateOrder(@RequestParam @Pattern(regexp = Enums.PATTERN_REGEX, message = "Invalid UUID format")
                                                    @NotBlank(message = "Customer UUID cannot be empty") String uuidOrderDetail,
                                                    @RequestParam @Pattern(regexp = Enums.PATTERN_REGEX, message = "Invalid UUID format")
                                                    @NotBlank(message = "Customer UUID cannot be empty") String uuidOrder) {
        OrderDTO orderDTO = orderService.updateTotalPrice(uuidOrderDetail, uuidOrder);
        URI location = URI.create("api/v1/orders/" + orderDTO.uuidOrder());
        return ResponseEntity.created(location)
                .body(new DataResponse(
                        CREATED.value(),
                        "Order updated",
                        orderDTO,
                        UtilsMethods.dateTimeNowFormatted(),
                        null
                ));
    }

    @DeleteMapping("/{uuid}")
    @Operation(summary = "Eliminar un pedido", description = "Elimina el pedido identificado por UUID.")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Pedido eliminado"),
            @ApiResponse(responseCode = "400", description = "UUID invalido"),
            @ApiResponse(responseCode = "404", description = "Pedido no encontrado")
    })
    public ResponseEntity<Void> deleteOrder(@PathVariable @Pattern(regexp = Enums.PATTERN_REGEX, message = "Invalid UUID format")
                                            @NotBlank(message = "Customer UUID cannot be empty") String uuid) {
        orderService.deleteOrder(uuid);
        return ResponseEntity.noContent().build();
    }

    public ResponseEntity<DataResponse> updateOrderFallback(String uuidOrderDetail, String uuidOrder, Throwable ex) {
        log.warn("Fallback triggered for updateOrder with uuidOrderDetail {} and uuidOrder {}. Reason: {}", uuidOrderDetail, uuidOrder, ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new DataResponse(
                        SERVICE_UNAVAILABLE.value(),
                        "Order service is currently unavailable. Please try again later.",
                        null,
                        UtilsMethods.dateTimeNowFormatted(),
                        Map.of("error", ex.getMessage())
                ));
    }
}
