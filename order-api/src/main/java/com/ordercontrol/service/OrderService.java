package com.ordercontrol.service;

import com.ordercontrol.client.CatalogClient;
import com.ordercontrol.client.CatalogProduct;
import com.ordercontrol.config.RabbitConfig;
import com.ordercontrol.dto.CreateOrderRequest;
import com.ordercontrol.dto.OrderCreatedEvent;
import com.ordercontrol.entity.Order;
import com.ordercontrol.entity.OrderStatus;
import com.ordercontrol.entity.OutboxEvent;
import com.ordercontrol.exception.InsufficientStockException;
import com.ordercontrol.exception.OrderNotFoundException;
import com.ordercontrol.exception.ProductNotFoundException;
import com.ordercontrol.repository.OrderRepository;
import com.ordercontrol.repository.OutboxEventRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class OrderService {

    /** Resultado de crear: {@code created=false} cuando la clave de idempotencia ya existía. */
    public record Result(Order order, boolean created) {
    }

    private final CatalogClient catalogClient;
    private final OrderRepository orders;
    private final OutboxEventRepository outbox;
    private final TransactionTemplate tx;
    private final JsonMapper jsonMapper;

    /**
     * La llamada al catálogo va FUERA de la transacción para no retener una conexión de BD
     * mientras se espera la red. Solo el guardado de orden + outbox es transaccional.
     */
    public Result create(UUID idempotencyKey, CreateOrderRequest request) {
        var existing = orders.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return new Result(existing.get(), false);
        }

        var product = catalogClient.findProduct(request.productId())
                .orElseThrow(() -> new ProductNotFoundException(request.productId()));
        if (product.stock() < request.quantity()) {
            throw new InsufficientStockException(request.productId(), request.quantity(), product.stock());
        }

        try {
            return new Result(tx.execute(status -> persist(idempotencyKey, request, product)), true);
        } catch (DataIntegrityViolationException e) {
            // Carrera: otra petición con la misma clave se guardó primero (UNIQUE en BD).
            return orders.findByIdempotencyKey(idempotencyKey)
                    .map(order -> new Result(order, false))
                    .orElseThrow(() -> e);
        }
    }

    @Transactional(readOnly = true)
    public Order get(Long id) {
        return orders.findById(id).orElseThrow(() -> new OrderNotFoundException(id));
    }

    @Transactional(readOnly = true)
    public List<Order> list(Instant since) {
        return since == null
                ? orders.findAllByOrderByIdAsc()
                : orders.findByCreatedAtGreaterThanEqualOrderByIdAsc(since);
    }

    /** Orden y evento de outbox se guardan en la misma transacción. */
    private Order persist(UUID idempotencyKey, CreateOrderRequest request, CatalogProduct product) {
        var now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var unitPrice = product.price().setScale(2, RoundingMode.HALF_UP);
        var total = unitPrice.multiply(BigDecimal.valueOf(request.quantity()));

        var order = orders.saveAndFlush(Order.builder()
                .productId(product.id())
                .productName(product.name())
                .quantity(request.quantity())
                .unitPrice(unitPrice)
                .total(total)
                .status(OrderStatus.CREATED)
                .idempotencyKey(idempotencyKey)
                .createdAt(now)
                .build());

        var event = new OrderCreatedEvent(UUID.randomUUID(), now, order.getId(), order.getProductId(),
                order.getQuantity(), order.getUnitPrice(), order.getTotal());
        outbox.save(OutboxEvent.builder()
                .id(event.eventId())
                .aggregateId(order.getId())
                .eventType(RabbitConfig.ROUTING_KEY_ORDER_CREATED)
                .payload(jsonMapper.writeValueAsString(event))
                .createdAt(now)
                .build());
        return Objects.requireNonNull(order);
    }
}
