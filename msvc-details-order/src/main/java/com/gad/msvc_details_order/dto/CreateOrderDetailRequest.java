package com.gad.msvc_details_order.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import com.gad.msvc_details_order.utils.Enums;
import jakarta.validation.constraints.*;


public record CreateOrderDetailRequest(
        @Pattern(regexp = Enums.PATTERN_REGEX, message = "Invalid UUID format")
        @NotBlank(message = "Order UUID cannot be empty")
        @Schema(example = "12f11c7a-0f6f-4be7-a127-7457511d5501", format = "uuid")
        @JsonProperty("uuid_order")
        String uuidOrder,

        @Pattern(regexp = Enums.PATTERN_REGEX, message = "Invalid UUID format")
        @NotBlank(message = "Customer UUID cannot be empty")
        @Schema(example = "953a7c78-703c-4116-9bae-ad4fd9076598", format = "uuid")
        @JsonProperty("uuid_product")
        String uuidProduct,

        @NotNull(message = "Amount cannot be null")
        @Min(value = 1, message = "The amount must be greater than 0")
        @Schema(example = "2")
        @JsonProperty("amount")
        Integer amount
) {
}
