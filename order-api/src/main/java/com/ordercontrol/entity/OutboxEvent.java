package com.ordercontrol.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Mensaje pendiente de publicar; se escribe en la misma transacción que la orden. */
@Entity
@Table(name = "outbox_event")
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OutboxEvent {

    /** Es el eventId del mensaje (header x-event-id). */
    @Id
    private UUID id;

    @Column(nullable = false)
    private Long aggregateId;

    /** Routing key con la que se publica (p. ej. order.created). */
    @Column(nullable = false, length = 100)
    private String eventType;

    @Column(nullable = false, columnDefinition = "text")
    private String payload;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Setter
    private Instant publishedAt;
}
