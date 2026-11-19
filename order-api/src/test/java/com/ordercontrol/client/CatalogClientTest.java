package com.ordercontrol.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.ordercontrol.exception.CatalogUnavailableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Cliente del catálogo con un servidor simulado y un circuit breaker real de ventana corta. */
class CatalogClientTest {

    private static final String PRODUCT_1 = "http://catalog/api/products/1";

    private MockRestServiceServer server;
    private CircuitBreaker breaker;
    private CatalogClient client;

    @BeforeEach
    void setUp() {
        var builder = RestClient.builder().baseUrl("http://catalog");
        server = MockRestServiceServer.bindTo(builder).build();
        breaker = CircuitBreaker.of("catalog", CircuitBreakerConfig.custom()
                .slidingWindowSize(4)
                .minimumNumberOfCalls(4)
                .failureRateThreshold(50)
                .build());
        client = new CatalogClient(builder.build(), breaker);
    }

    @Test
    void devuelveElProductoCuandoElCatalogoResponde200() {
        server.expect(requestTo(PRODUCT_1)).andRespond(withSuccess("""
                {"success": true, "message": "ok",
                 "data": {"id": 1, "name": "Teclado", "description": "x", "price": 10.5, "stock": 3,
                          "createdAt": "2026-11-19T10:00:00", "updatedAt": "2026-11-19T10:00:00"}}
                """, MediaType.APPLICATION_JSON));

        var product = client.findProduct(1L);

        assertThat(product).hasValueSatisfying(p -> {
            assertThat(p.name()).isEqualTo("Teclado");
            assertThat(p.price()).isEqualByComparingTo(new BigDecimal("10.5"));
            assertThat(p.stock()).isEqualTo(3);
        });
    }

    @Test
    void devuelveVacioConCatalogo404YNoCuentaComoFalla() {
        server.expect(times(6), requestTo(PRODUCT_1)).andRespond(withResourceNotFound()
                .body("{\"success\": false, \"message\": \"not found\", \"data\": null}")
                .contentType(MediaType.APPLICATION_JSON));

        for (int i = 0; i < 6; i++) {
            assertThat(client.findProduct(1L)).isEmpty();
        }

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void lanzaCatalogUnavailableCuandoElCatalogoDevuelve500() {
        server.expect(requestTo(PRODUCT_1)).andRespond(withServerError());

        assertThatThrownBy(() -> client.findProduct(1L)).isInstanceOf(CatalogUnavailableException.class);
    }

    @Test
    void elCircuitoSeAbreTrasVariasFallasYDejaDeLlamarAlCatalogo() {
        // Solo se esperan 4 llamadas reales: la quinta no debe llegar al servidor.
        server.expect(times(4), requestTo(PRODUCT_1)).andRespond(withServerError());

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> client.findProduct(1L)).isInstanceOf(CatalogUnavailableException.class);
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        assertThatThrownBy(() -> client.findProduct(1L))
                .isInstanceOf(CatalogUnavailableException.class)
                .hasCauseInstanceOf(CallNotPermittedException.class);
        server.verify();
    }

    @Test
    void conElCircuitoAbiertoNoSeLlamaAlCatalogo() {
        breaker.transitionToOpenState();

        assertThatThrownBy(() -> client.findProduct(1L))
                .isInstanceOf(CatalogUnavailableException.class)
                .hasCauseInstanceOf(CallNotPermittedException.class);
        server.verify(); // no se esperaba ninguna petición
    }
}
