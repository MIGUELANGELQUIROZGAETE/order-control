package com.ordercontrol.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ordercontrol.client.CatalogClient;
import com.ordercontrol.client.CatalogProduct;
import com.ordercontrol.dto.CreateOrderRequest;
import com.ordercontrol.entity.Order;
import com.ordercontrol.entity.OrderStatus;
import com.ordercontrol.entity.OutboxEvent;
import com.ordercontrol.exception.CatalogUnavailableException;
import com.ordercontrol.exception.InsufficientStockException;
import com.ordercontrol.exception.OrderNotFoundException;
import com.ordercontrol.exception.ProductNotFoundException;
import com.ordercontrol.repository.OrderRepository;
import com.ordercontrol.repository.OutboxEventRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class OrderServiceTest {

    private final CatalogClient catalogClient = mock(CatalogClient.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final OutboxEventRepository outbox = mock(OutboxEventRepository.class);
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    private OrderService service;

    private final UUID key = UUID.randomUUID();
    private final CatalogProduct product = new CatalogProduct(1L, "Teclado", new BigDecimal("10.5"), 5);

    @BeforeEach
    void setUp() {
        var tx = new TransactionTemplate(mock(PlatformTransactionManager.class));
        service = new OrderService(catalogClient, orders, outbox, tx, jsonMapper);
        // Simula la asignación de id que hace la BD al guardar.
        when(orders.saveAndFlush(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            ReflectionTestUtils.setField(o, "id", 7L);
            return o;
        });
    }

    @Test
    void creaLaOrdenCalculaElTotalYGuardaElEventoDeOutbox() throws Exception {
        when(orders.findByIdempotencyKey(key)).thenReturn(Optional.empty());
        when(catalogClient.findProduct(1L)).thenReturn(Optional.of(product));

        var result = service.create(key, new CreateOrderRequest(1L, 2));

        assertThat(result.created()).isTrue();
        var order = result.order();
        assertThat(order.getId()).isEqualTo(7L);
        assertThat(order.getProductName()).isEqualTo("Teclado");
        assertThat(order.getUnitPrice()).isEqualByComparingTo("10.50");
        assertThat(order.getTotal()).isEqualByComparingTo("21.00");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(order.getIdempotencyKey()).isEqualTo(key);

        var captor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).save(captor.capture());
        var event = captor.getValue();
        assertThat(event.getEventType()).isEqualTo("order.created");
        assertThat(event.getAggregateId()).isEqualTo(7L);
        assertThat(event.getPublishedAt()).isNull();
        var payload = jsonMapper.readTree(event.getPayload());
        assertThat(payload.get("eventId").asString()).isEqualTo(event.getId().toString());
        assertThat(payload.get("orderId").asLong()).isEqualTo(7L);
        assertThat(payload.get("productId").asLong()).isEqualTo(1L);
        assertThat(payload.get("quantity").asInt()).isEqualTo(2);
        assertThat(payload.get("total").decimalValue()).isEqualByComparingTo("21.00");
        assertThat(Instant.parse(payload.get("occurredAt").asString())).isNotNull();
    }

    @Test
    void conLaMismaClaveDevuelveLaOrdenExistenteSinLlamarAlCatalogo() {
        var existing = Order.builder().id(3L).idempotencyKey(key).build();
        when(orders.findByIdempotencyKey(key)).thenReturn(Optional.of(existing));

        var result = service.create(key, new CreateOrderRequest(1L, 2));

        assertThat(result.created()).isFalse();
        assertThat(result.order()).isSameAs(existing);
        verifyNoInteractions(catalogClient, outbox);
        verify(orders, never()).saveAndFlush(any());
    }

    @Test
    void siOtraPeticionGanaLaCarreraDevuelveSuOrden() {
        var winner = Order.builder().id(3L).idempotencyKey(key).build();
        when(orders.findByIdempotencyKey(key)).thenReturn(Optional.empty(), Optional.of(winner));
        when(catalogClient.findProduct(1L)).thenReturn(Optional.of(product));
        when(orders.saveAndFlush(any(Order.class))).thenThrow(new DataIntegrityViolationException("uk_orders_idempotency_key"));

        var result = service.create(key, new CreateOrderRequest(1L, 2));

        assertThat(result.created()).isFalse();
        assertThat(result.order()).isSameAs(winner);
        verify(outbox, never()).save(any());
    }

    @Test
    void sinStockSuficienteLanzaConflictoYNoGuardaNada() {
        when(orders.findByIdempotencyKey(key)).thenReturn(Optional.empty());
        when(catalogClient.findProduct(1L)).thenReturn(Optional.of(product));

        assertThatThrownBy(() -> service.create(key, new CreateOrderRequest(1L, 6)))
                .isInstanceOf(InsufficientStockException.class);

        verify(orders, never()).saveAndFlush(any());
        verifyNoInteractions(outbox);
    }

    @Test
    void conStockExactoSiSeCrea() {
        when(orders.findByIdempotencyKey(key)).thenReturn(Optional.empty());
        when(catalogClient.findProduct(1L)).thenReturn(Optional.of(product));

        assertThat(service.create(key, new CreateOrderRequest(1L, 5)).created()).isTrue();
    }

    @Test
    void siElProductoNoExisteLanzaNotFound() {
        when(orders.findByIdempotencyKey(key)).thenReturn(Optional.empty());
        when(catalogClient.findProduct(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(key, new CreateOrderRequest(99L, 1)))
                .isInstanceOf(ProductNotFoundException.class);
    }

    @Test
    void conCircuitoAbiertoElClienteFallaYNoSeGuardaNada() {
        when(orders.findByIdempotencyKey(key)).thenReturn(Optional.empty());
        when(catalogClient.findProduct(1L))
                .thenThrow(new CatalogUnavailableException("circuit breaker open", null));

        assertThatThrownBy(() -> service.create(key, new CreateOrderRequest(1L, 1)))
                .isInstanceOf(CatalogUnavailableException.class);

        verify(orders, never()).saveAndFlush(any());
        verifyNoInteractions(outbox);
    }

    @Test
    void getLanzaNotFoundSiNoExiste() {
        when(orders.findById(5L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(5L)).isInstanceOf(OrderNotFoundException.class);
    }

    @Test
    void listFiltraPorSinceSoloSiSeIndica() {
        var since = Instant.parse("2026-11-19T10:00:00Z");
        when(orders.findAllByOrderByIdAsc()).thenReturn(List.of());
        when(orders.findByCreatedAtGreaterThanEqualOrderByIdAsc(since)).thenReturn(List.of());

        service.list(null);
        service.list(since);

        verify(orders).findAllByOrderByIdAsc();
        verify(orders).findByCreatedAtGreaterThanEqualOrderByIdAsc(since);
    }
}
