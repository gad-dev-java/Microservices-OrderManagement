package com.gad.msvc_customer.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CustomerRequest(
        @Schema(example = "Andrea")
        @JsonProperty("name")
        @NotBlank(message = "Name cannot be empty")
        @Size(min = 3, max = 50, message = "Name must be between 3 and 50 characters")
        String name,

        @Schema(example = "Garcia")
        @JsonProperty("last_name")
        @NotBlank(message = "Last name cannot be empty")
        @Size(min = 3, max = 50, message = "Last name must be between 3 and 50 characters")
        String lastName,

        @Schema(format = "password", accessMode = Schema.AccessMode.WRITE_ONLY,
                description = "Contrasena del cliente; usar solamente datos de prueba en local.")
        @JsonProperty("password")
        @NotBlank(message = "Password cannot be empty")
        @Size(min = 5, max = 50, message = "Password must be between 5 and 50 characters")
        String password,

        @Schema(example = "andrea@example.invalid", format = "email")
        @JsonProperty("email")
        @NotBlank(message = "Email cannot be empty")
        @Email(message = "Email is not valid")
        String email,

        @Schema(example = "912345678")
        @JsonProperty("phone")
        @NotBlank(message = "Phone cannot be empty")
        @Pattern(regexp = "^9\\d{8}$", message = "Phone number must be exactly 9 digits and start with 9")
        String phone
) {
}
