package com.gad.msvc_customer.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import com.gad.msvc_customer.dto.CustomerDTO;
import com.gad.msvc_customer.dto.CustomerRequest;
import com.gad.msvc_customer.dto.CustomerUpdateRequest;
import com.gad.msvc_customer.dto.DataResponse;
import com.gad.msvc_customer.service.CustomerService;
import com.gad.msvc_customer.utils.Enums;
import com.gad.msvc_customer.utils.UtilsMethods;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

import static org.springframework.http.HttpStatus.CREATED;
import static org.springframework.http.HttpStatus.OK;

@Validated
@Tag(name = "Customers", description = "Operaciones de customers")
@RestController
@RequestMapping("api/v1/customers")
@RequiredArgsConstructor
public class CustomerController {
    private final CustomerService customerService;

    @GetMapping("/email/{email}")
    @Operation(summary = "Buscar un cliente por email", description = "Consulta utilizada por OAuth para obtener roles y permisos.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Cliente encontrado"),
            @ApiResponse(responseCode = "400", description = "Email invalido"),
            @ApiResponse(responseCode = "404", description = "Cliente no encontrado")
    })
    public ResponseEntity<DataResponse> getCustomerByEmail(@PathVariable @Email(message = "Email is not valid") @NotBlank(message = "Phone cannot be empty") String email) {
        return ResponseEntity.ok().body(new DataResponse(
                OK.value(),
                "Customer found",
                customerService.getCustomerRolesAndPermissionsByEmail(email),
                UtilsMethods.dateTimeNowFormatted(),
                null
        ));
    }

    @GetMapping("/{uuid}")
    @Operation(summary = "Consultar un cliente", description = "Obtiene un cliente mediante su UUID.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Cliente encontrado"),
            @ApiResponse(responseCode = "400", description = "UUID invalido"),
            @ApiResponse(responseCode = "404", description = "Cliente no encontrado")
    })
    public ResponseEntity<DataResponse> getCustomerByUuid(@PathVariable @Pattern(regexp = Enums.PATTERN_REGEX, message = "Invalid UUID format")
                                                              @NotBlank(message = "Customer UUID cannot be empty") String uuid) {
        return ResponseEntity.ok().body(new DataResponse(
                OK.value(),
                "Customer found",
                customerService.getCustomerByUuid(uuid),
                UtilsMethods.dateTimeNowFormatted(),
                null
        ));
    }

    @PostMapping
    @Operation(summary = "Registrar un cliente", description = "Crea un cliente a partir de los datos del cuerpo JSON.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Cliente creado"),
            @ApiResponse(responseCode = "400", description = "Datos invalidos o cliente duplicado")
    })
    public ResponseEntity<DataResponse> createCustomer(@Valid @RequestBody CustomerRequest customerRequest) {
        CustomerDTO customerDTO = customerService.createCustomer(customerRequest);
        URI location = URI.create("api/v1/customers/" + customerDTO.uuid());
        return ResponseEntity.created(location)
                .body(new DataResponse(
                        CREATED.value(),
                        "Customer created successfully",
                        customerDTO,
                        UtilsMethods.dateTimeNowFormatted(),
                        null
                ));
    }

    @PutMapping
    @Operation(summary = "Actualizar el cliente autenticado", description = "Extrae el UUID del cliente del JWT enviado mediante Authorize.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Cliente actualizado"),
            @ApiResponse(responseCode = "400", description = "Datos invalidos"),
            @ApiResponse(responseCode = "401", description = "JWT no valido"),
            @ApiResponse(responseCode = "404", description = "Cliente no encontrado")
    })
    @SecurityRequirement(name = "bearerAuth")
    public ResponseEntity<DataResponse> updateCustomer(@Parameter(hidden = true) @RequestHeader("Authorization") String bearerToken,
                                                       @Valid @RequestBody CustomerUpdateRequest customerRequest) {
        CustomerDTO customerDb = customerService.updateCustomer(bearerToken, customerRequest);
        URI location = URI.create("api/v1/customers/" + customerDb.uuid());
        return ResponseEntity.created(location)
                .body(new DataResponse(
                        CREATED.value(),
                        "Customer updated successfully",
                        customerDb,
                        UtilsMethods.dateTimeNowFormatted(),
                        null
                ));
    }
}
