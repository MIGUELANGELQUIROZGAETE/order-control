package com.ordercontrol.controller;

import com.ordercontrol.dto.CreateOrderRequest;
import com.ordercontrol.dto.OrderResponse;
import com.ordercontrol.service.OrderService;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    /** 201 si se crea la orden; 200 con la misma orden si la Idempotency-Key ya se usó. */
    @PostMapping
    public ResponseEntity<OrderResponse> create(
            @RequestHeader("Idempotency-Key") UUID idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        var result = orderService.create(idempotencyKey, request);
        var body = OrderResponse.from(result.order());
        return result.created()
                ? ResponseEntity.created(URI.create("/api/orders/" + body.id())).body(body)
                : ResponseEntity.ok(body);
    }

    @GetMapping("/{id}")
    public OrderResponse get(@PathVariable Long id) {
        return OrderResponse.from(orderService.get(id));
    }

    /** {@code since}: instante ISO-8601 con zona (p. ej. 2026-11-19T10:00:00Z). */
    @GetMapping
    public List<OrderResponse> list(@RequestParam(required = false) Instant since) {
        return orderService.list(since).stream().map(OrderResponse::from).toList();
    }
}
