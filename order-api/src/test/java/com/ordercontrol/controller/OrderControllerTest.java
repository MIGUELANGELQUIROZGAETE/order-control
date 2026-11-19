package com.ordercontrol.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ordercontrol.dto.CreateOrderRequest;
import com.ordercontrol.entity.Order;
import com.ordercontrol.entity.OrderStatus;
import com.ordercontrol.exception.CatalogUnavailableException;
import com.ordercontrol.exception.InsufficientStockException;
import com.ordercontrol.exception.OrderNotFoundException;
import com.ordercontrol.exception.ProductNotFoundException;
import com.ordercontrol.service.OrderService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OrderController.class)
class OrderControllerTest {

    private static final String KEY = "6f1c7a52-0d3e-4b57-9a0e-2f4b8c1d9e10";
    private static final String BODY = "{\"productId\": 1, \"quantity\": 2}";

    @Autowired
    MockMvc mockMvc;

    @MockitoBean
    OrderService orderService;

    private Order order() {
        return Order.builder()
                .id(7L).productId(1L).productName("Teclado").quantity(2)
                .unitPrice(new BigDecimal("10.50")).total(new BigDecimal("21.00"))
                .status(OrderStatus.CREATED).idempotencyKey(UUID.fromString(KEY))
                .createdAt(Instant.parse("2026-11-19T10:00:00Z"))
                .build();
    }

    @Test
    void postCreaLaOrdenYResponde201ConElContrato() throws Exception {
        when(orderService.create(eq(UUID.fromString(KEY)), any(CreateOrderRequest.class)))
                .thenReturn(new OrderService.Result(order(), true));

        mockMvc.perform(post("/api/orders").header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/orders/7"))
                .andExpect(jsonPath("$.id").value(7))
                .andExpect(jsonPath("$.productId").value(1))
                .andExpect(jsonPath("$.productName").value("Teclado"))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.unitPrice").value(10.5))
                .andExpect(jsonPath("$.total").value(21.0))
                .andExpect(jsonPath("$.status").value("CREATED"))
                .andExpect(jsonPath("$.createdAt").value("2026-11-19T10:00:00Z"))
                .andExpect(jsonPath("$.idempotencyKey").doesNotExist());
    }

    @Test
    void postConClaveRepetidaResponde200() throws Exception {
        when(orderService.create(any(), any())).thenReturn(new OrderService.Result(order(), false));

        mockMvc.perform(post("/api/orders").header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(7));
    }

    @Test
    void postSinIdempotencyKeyResponde400() throws Exception {
        mockMvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void postConIdempotencyKeyQueNoEsUuidResponde400() throws Exception {
        mockMvc.perform(post("/api/orders").header("Idempotency-Key", "no-es-uuid")
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void postConCantidadInvalidaResponde400() throws Exception {
        mockMvc.perform(post("/api/orders").header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"productId\": 1, \"quantity\": 0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value("validation failed: quantity must be greater than or equal to 1"));
    }

    @Test
    void postConStockInsuficienteResponde409() throws Exception {
        when(orderService.create(any(), any())).thenThrow(new InsufficientStockException(1L, 2, 1));

        mockMvc.perform(post("/api/orders").header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void postConProductoInexistenteResponde404() throws Exception {
        when(orderService.create(any(), any())).thenThrow(new ProductNotFoundException(1L));

        mockMvc.perform(post("/api/orders").header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void postConCatalogoNoDisponibleResponde503ConElMensajeDelContrato() throws Exception {
        when(orderService.create(any(), any()))
                .thenThrow(new CatalogUnavailableException("circuit breaker open", null));

        mockMvc.perform(post("/api/orders").header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().json("{\"success\": false, \"message\": \"catalog unavailable\"}", true));
    }

    @Test
    void getPorIdDevuelveLaOrden() throws Exception {
        when(orderService.get(7L)).thenReturn(order());

        mockMvc.perform(get("/api/orders/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(7));
    }

    @Test
    void getPorIdInexistenteResponde404() throws Exception {
        when(orderService.get(8L)).thenThrow(new OrderNotFoundException(8L));

        mockMvc.perform(get("/api/orders/8"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void getListaAceptaSince() throws Exception {
        var since = Instant.parse("2026-11-19T10:00:00Z");
        when(orderService.list(since)).thenReturn(List.of(order()));

        mockMvc.perform(get("/api/orders").param("since", "2026-11-19T10:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(7));
        verify(orderService).list(since);
    }

    @Test
    void getListaSinSinceDevuelveTodas() throws Exception {
        when(orderService.list(null)).thenReturn(List.of(order(), order()));

        mockMvc.perform(get("/api/orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void getListaConSinceInvalidoResponde400() throws Exception {
        mockMvc.perform(get("/api/orders").param("since", "ayer"))
                .andExpect(status().isBadRequest());
    }
}
