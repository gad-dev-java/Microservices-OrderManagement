package com.gad.msvc_details_order.model;

import lombok.*;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@ToString
@Entity
@Table(name = "order_details")
public class OrderDetail {
    @Id
    @Column(name = "uuid_detail", nullable = false)
    private UUID uuidDetail = UUID.randomUUID();

    @Column(name = "uuid_order", nullable = false)
    private UUID uuidOrder;

    @Column(name = "uuid_product", nullable = false)
    private UUID uuidProduct;

    @Column(nullable = false)
    private Integer amount;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 2)
    private BigDecimal unitPrice;
}
