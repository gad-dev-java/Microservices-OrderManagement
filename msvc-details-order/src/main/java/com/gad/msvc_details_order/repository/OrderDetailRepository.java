package com.gad.msvc_details_order.repository;

import com.gad.msvc_details_order.model.OrderDetail;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface OrderDetailRepository extends JpaRepository<OrderDetail, UUID> {
    Optional<OrderDetail> findByUuidDetail(UUID uuidDetail);
}
