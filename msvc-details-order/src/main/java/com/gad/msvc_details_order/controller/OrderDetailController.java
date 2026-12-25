package com.gad.msvc_details_order.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

import com.gad.msvc_details_order.dto.CreateOrderDetailRequest;
import com.gad.msvc_details_order.dto.DataResponse;
import com.gad.msvc_details_order.dto.OrderDetailDTO;
import com.gad.msvc_details_order.service.OrderDetailService;
import com.gad.msvc_details_order.utils.Enums;
import com.gad.msvc_details_order.utils.FormatterDateTime;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import jakarta.validation.Valid;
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

@Slf4j
@Validated
@Tag(name = "Order details", description = "Operaciones de order details")
@RestController
@RequestMapping("api/v1/order-details")
@RequiredArgsConstructor
public class OrderDetailController {
    private final OrderDetailService orderDetailService;

    @CircuitBreaker(name = "createOrderDetailCircuitBreaker", fallbackMethod = "createOrderDetailFallback")
    @Retry(name = "createOrderDetailRetry", fallbackMethod = "createOrderDetailFallback")
    @PostMapping
    @Operation(summary = "Crear un detalle de pedido", description = "Consulta Products y Orders para crear el detalle con el precio y la cantidad.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Detalle creado"),
            @ApiResponse(responseCode = "400", description = "Datos invalidos"),
            @ApiResponse(responseCode = "503", description = "Dependencia o servicio temporalmente no disponible")
    })
    public ResponseEntity<DataResponse> createOrderDetail(@RequestBody @Valid CreateOrderDetailRequest createOrderDetailRequest) {
        OrderDetailDTO orderDetailDTO = orderDetailService.createOrderDetail(createOrderDetailRequest);
        URI location = URI.create("api/v1/order-details/" + orderDetailDTO.uuidDetail());

        return ResponseEntity.created(location).body(new DataResponse(
                HttpStatus.CREATED.value(),
                "Order detail created",
                orderDetailDTO,
                FormatterDateTime.dateTimeNowFormatted(),
                null
        ));
    }


    @CircuitBreaker(name = "getOrderDetailByUuidCircuitBreaker", fallbackMethod = "getOrderDetailByUuidFallback")
    @Retry(name = "getOrderDetailByUuidRetry", fallbackMethod = "getOrderDetailByUuidFallback")
    @GetMapping("/{uuid}")
    @Operation(summary = "Consultar un detalle de pedido", description = "Obtiene el detalle por UUID; el fallback responde 503 si la consulta falla.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Detalle encontrado"),
            @ApiResponse(responseCode = "400", description = "UUID invalido"),
            @ApiResponse(responseCode = "503", description = "Servicio temporalmente no disponible")
    })
    public ResponseEntity<DataResponse> getOrderDetailByUuid(@PathVariable @Pattern(regexp = Enums.PATTERN_REGEX, message = "Invalid UUID format")
                                                             @NotBlank(message = "Customer UUID cannot be empty") String uuid) {
        return ResponseEntity.ok().body(new DataResponse(
                HttpStatus.OK.value(),
                "Order detail found",
                orderDetailService.findOrderDetailByUuid(uuid),
                FormatterDateTime.dateTimeNowFormatted(),
                null
        ));
    }

    public ResponseEntity<DataResponse> createOrderDetailFallback(CreateOrderDetailRequest createOrderDetailRequest, Throwable ex) {
        log.warn("Fallback triggered for createOrderDetail with request {}. Reason: {}", createOrderDetailRequest, ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new DataResponse(
                        HttpStatus.SERVICE_UNAVAILABLE.value(),
                        "Order Detail service is currently unavailable. Please try again later.",
                        null,
                        FormatterDateTime.dateTimeNowFormatted(),
                        Map.of("error", ex.getMessage())
                ));
    }

    public ResponseEntity<DataResponse> getOrderDetailByUuidFallback(String uuid, Throwable ex) {
        log.warn("Fallback triggered for getOrderDetailByUuid with uuid {}. Reason: {}", uuid, ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new DataResponse(
                        HttpStatus.SERVICE_UNAVAILABLE.value(),
                        "Order Detail service is currently unavailable. Please try again later.",
                        null,
                        FormatterDateTime.dateTimeNowFormatted(),
                        Map.of("error", ex.getMessage())
                ));
    }
}
