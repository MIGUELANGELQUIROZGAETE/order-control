-- Outbox: el evento se inserta en la misma transacción que la orden; un publicador @Scheduled
-- lo envía a RabbitMQ y marca published_at.
CREATE TABLE outbox_event (
    id            UUID         PRIMARY KEY,           -- eventId del mensaje
    aggregate_id  BIGINT       NOT NULL,              -- id de la orden
    event_type    VARCHAR(100) NOT NULL,              -- routing key (order.created)
    payload       TEXT         NOT NULL,              -- JSON del mensaje
    created_at    TIMESTAMPTZ  NOT NULL,
    published_at  TIMESTAMPTZ
);

-- Solo indexa lo pendiente: es lo único que consulta el publicador.
CREATE INDEX idx_outbox_event_pending ON outbox_event (created_at) WHERE published_at IS NULL;
