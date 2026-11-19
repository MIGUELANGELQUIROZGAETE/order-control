package com.ordercontrol.repository;

import com.ordercontrol.entity.Order;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderRepository extends JpaRepository<Order, Long> {

    Optional<Order> findByIdempotencyKey(UUID idempotencyKey);

    List<Order> findByCreatedAtGreaterThanEqualOrderByIdAsc(Instant since);

    List<Order> findAllByOrderByIdAsc();
}
