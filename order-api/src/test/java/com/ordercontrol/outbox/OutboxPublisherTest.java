package com.ordercontrol.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ordercontrol.entity.OutboxEvent;
import com.ordercontrol.repository.OutboxEventRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

class OutboxPublisherTest {

    private final OutboxEventRepository repository = mock(OutboxEventRepository.class);
    private final RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
    private final RabbitOperations operations = mock(RabbitOperations.class);
    private OutboxPublisher publisher;

    private final OutboxEvent event = OutboxEvent.builder()
            .id(UUID.randomUUID()).aggregateId(7L).eventType("order.created")
            .payload("{\"orderId\":7}").createdAt(Instant.now()).build();

    @BeforeEach
    void setUp() {
        publisher = new OutboxPublisher(repository, rabbitTemplate);
        ReflectionTestUtils.setField(publisher, "batchSize", 50);
        ReflectionTestUtils.setField(publisher, "confirmTimeoutMs", 1000L);
        when(repository.lockPending(50)).thenReturn(List.of(event));
    }

    @Test
    void publicaElMensajeJsonConEventIdYMarcaPublishedAt() {
        when(rabbitTemplate.invoke(any())).thenAnswer(inv ->
                ((RabbitOperations.OperationsCallback<?>) inv.getArgument(0)).doInRabbit(operations));

        publisher.publishPending();

        var captor = ArgumentCaptor.forClass(Message.class);
        verify(operations).send(eq("orders"), eq("order.created"), captor.capture());
        verify(operations).waitForConfirmsOrDie(anyLong());
        var props = captor.getValue().getMessageProperties();
        assertThat(props.getContentType()).isEqualTo(MessageProperties.CONTENT_TYPE_JSON);
        assertThat(props.getHeaders()).containsEntry("x-event-id", event.getId().toString());
        assertThat(new String(captor.getValue().getBody())).isEqualTo("{\"orderId\":7}");
        assertThat(event.getPublishedAt()).isNotNull();
    }

    @Test
    void siElBrokerFallaElEventoQuedaPendiente() {
        when(rabbitTemplate.invoke(any())).thenThrow(new AmqpConnectException(new RuntimeException("broker caído")));

        publisher.publishPending();

        assertThat(event.getPublishedAt()).isNull();
    }
}
