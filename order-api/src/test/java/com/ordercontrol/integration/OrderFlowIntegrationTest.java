package com.ordercontrol.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ordercontrol.client.CatalogClient;
import com.ordercontrol.client.CatalogProduct;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Integración con PostgreSQL y RabbitMQ reales (Testcontainers + @ServiceConnection):
 * crear orden -> fila de outbox -> el publicador la envía -> el mensaje llega a una cola de prueba.
 * El catálogo se simula (su contrato se prueba con Pact).
 */
@Testcontainers // antes que @SpringBootTest: el contexto se cierra primero y luego se paran los contenedores
@SpringBootTest(properties = {
        "outbox.publish-interval=200ms",
        "management.endpoint.health.show-components=always"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OrderFlowIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer rabbit = new RabbitMQContainer("rabbitmq:4-management-alpine");

    @Autowired MockMvc mockMvc;
    @Autowired RabbitTemplate rabbitTemplate;
    @Autowired RabbitAdmin rabbitAdmin;
    @Autowired JdbcTemplate jdbc;
    @Autowired JsonMapper jsonMapper;

    @Autowired CircuitBreakerRegistry circuitBreakerRegistry;

    @MockitoBean CatalogClient catalogClient;

    @Test
    void crearOrdenPublicaElEventoOrderCreatedEnRabbit() throws Exception {
        // Cola de prueba enlazada al exchange `orders` (el consumidor real declara la suya).
        rabbitAdmin.initialize();
        var queue = new Queue("test.order-created"); // durable: RabbitMQ 4 no admite colas transitorias no exclusivas
        rabbitAdmin.declareQueue(queue);
        rabbitAdmin.declareBinding(BindingBuilder.bind(queue).to(new TopicExchange("orders")).with("order.created"));
        when(catalogClient.findProduct(1L))
                .thenReturn(Optional.of(new CatalogProduct(1L, "Teclado", new BigDecimal("10.5"), 5)));

        mockMvc.perform(post("/api/orders")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\": 1, \"quantity\": 2}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.total").value(21.0));

        var message = rabbitTemplate.receive("test.order-created", 10_000);

        assertThat(message).as("mensaje en la cola de prueba").isNotNull();
        assertThat(message.getMessageProperties().getContentType()).isEqualTo(MessageProperties.CONTENT_TYPE_JSON);
        var body = jsonMapper.readTree(new String(message.getBody()));
        assertThat(message.getMessageProperties().getHeaders())
                .containsEntry("x-event-id", body.get("eventId").asString());
        assertThat(body.get("orderId").asLong()).isPositive();
        assertThat(body.get("productId").asLong()).isEqualTo(1L);
        assertThat(body.get("quantity").asInt()).isEqualTo(2);
        assertThat(body.get("unitPrice").decimalValue()).isEqualByComparingTo("10.50");
        assertThat(body.get("total").decimalValue()).isEqualByComparingTo("21.00");

        // El publicador marca published_at tras la confirmación del broker.
        var eventId = UUID.fromString(body.get("eventId").asString());
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT published_at IS NOT NULL FROM outbox_event WHERE id = ?", Boolean.class, eventId)).isTrue());
    }

    @Test
    void laMismaIdempotencyKeyDevuelveLaMismaOrdenSinDuplicarFilas() throws Exception {
        when(catalogClient.findProduct(2L))
                .thenReturn(Optional.of(new CatalogProduct(2L, "Mouse", new BigDecimal("5.00"), 10)));
        var key = UUID.randomUUID().toString();

        var first = mockMvc.perform(post("/api/orders").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"productId\": 2, \"quantity\": 1}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        var second = mockMvc.perform(post("/api/orders").header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"productId\": 2, \"quantity\": 1}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(jsonMapper.readTree(second)).isEqualTo(jsonMapper.readTree(first));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders WHERE idempotency_key = ?::uuid",
                Integer.class, key)).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM outbox_event e JOIN orders o ON o.id = e.aggregate_id
                WHERE o.idempotency_key = ?::uuid""", Integer.class, key)).isEqualTo(1);
    }

    @Test
    void laReadinessIncluyeBaseDeDatosYRabbit() throws Exception {
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components.db.status").value("UP"))
                .andExpect(jsonPath("$.components.rabbit.status").value("UP"));
    }

    @Test
    void resilience4jAplicaLaConfiguracionDelCircuitBreakerDesdeProperties() {
        var config = circuitBreakerRegistry.circuitBreaker("catalog").getCircuitBreakerConfig();

        assertThat(config.getSlidingWindowSize()).isEqualTo(10);
        assertThat(config.getMinimumNumberOfCalls()).isEqualTo(5);
        assertThat(config.getFailureRateThreshold()).isEqualTo(50f);
    }
}
