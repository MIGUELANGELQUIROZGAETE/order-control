package com.ordercontrol.outbox;

import com.ordercontrol.config.RabbitConfig;
import com.ordercontrol.entity.OutboxEvent;
import com.ordercontrol.repository.OutboxEventRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publicador del patrón outbox: envía a RabbitMQ los eventos sin publicar y marca published_at.
 * Garantía al menos una vez: si falla el broker o la confirmación, la fila queda sin marcar y se
 * reintenta en el siguiente ciclo (el consumidor es idempotente por eventId).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class OutboxPublisher {

    static final String HEADER_EVENT_ID = "x-event-id";

    private final OutboxEventRepository outbox;
    private final RabbitTemplate rabbitTemplate;

    @Value("${outbox.batch-size:50}")
    private int batchSize;

    @Value("${outbox.confirm-timeout-ms:5000}")
    private long confirmTimeoutMs;

    @Scheduled(fixedDelayString = "${outbox.publish-interval:1s}")
    @Transactional
    public void publishPending() {
        var pending = outbox.lockPending(batchSize);
        if (pending.isEmpty()) {
            return;
        }
        try {
            rabbitTemplate.invoke(ops -> {
                pending.forEach(event ->
                        ops.send(RabbitConfig.EXCHANGE, event.getEventType(), toMessage(event)));
                ops.waitForConfirmsOrDie(confirmTimeoutMs);
                return null;
            });
        } catch (AmqpException e) {
            log.warn("outbox: no se pudo publicar {} evento(s), se reintentará: {}", pending.size(), e.getMessage());
            return;
        }
        var now = Instant.now();
        pending.forEach(event -> event.setPublishedAt(now));
        log.info("outbox: {} evento(s) publicado(s)", pending.size());
    }

    private static Message toMessage(OutboxEvent event) {
        var id = event.getId().toString();
        return MessageBuilder.withBody(event.getPayload().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding(StandardCharsets.UTF_8.name())
                .setMessageId(id)
                .setHeader(HEADER_EVENT_ID, id)
                .build();
    }
}
