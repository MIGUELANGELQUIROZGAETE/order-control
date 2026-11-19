package com.ordercontrol.dto;

import com.ordercontrol.entity.Order;
import com.ordercontrol.entity.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;

/** Respuesta del contrato de órdenes (no expone la clave de idempotencia). */
public record OrderResponse(
        Long id,
        Long productId,
        String productName,
        Integer quantity,
        BigDecimal unitPrice,
        BigDecimal total,
        OrderStatus status,
        Instant createdAt) {

    public static OrderResponse from(Order o) {
        return new OrderResponse(o.getId(), o.getProductId(), o.getProductName(), o.getQuantity(),
                o.getUnitPrice(), o.getTotal(), o.getStatus(), o.getCreatedAt());
    }
}
