package com.ordercontrol.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Mensaje order.created del contrato de mensajería. */
public record OrderCreatedEvent(
        UUID eventId,
        Instant occurredAt,
        Long orderId,
        Long productId,
        Integer quantity,
        BigDecimal unitPrice,
        BigDecimal total) {
}
