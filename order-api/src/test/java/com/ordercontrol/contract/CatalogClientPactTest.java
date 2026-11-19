package com.ordercontrol.contract;

import static org.assertj.core.api.Assertions.assertThat;

import au.com.dius.pact.consumer.MockServer;
import au.com.dius.pact.consumer.dsl.PactDslJsonBody;
import au.com.dius.pact.consumer.dsl.PactDslWithProvider;
import au.com.dius.pact.consumer.junit5.PactConsumerTestExt;
import au.com.dius.pact.consumer.junit5.PactTestFor;
import au.com.dius.pact.core.model.PactSpecVersion;
import au.com.dius.pact.core.model.RequestResponsePact;
import au.com.dius.pact.core.model.annotations.Pact;
import com.ordercontrol.client.CatalogClient;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.web.client.RestClient;

/**
 * Pact del consumidor order-api hacia el proveedor catalog-api: GET /api/products/{id}.
 * Solo se declaran los campos que order-api realmente usa (id, name, price, stock).
 * El pact se escribe en target/pacts/order-api-catalog-api.json.
 */
@ExtendWith(PactConsumerTestExt.class)
@PactTestFor(providerName = "catalog-api", pactVersion = PactSpecVersion.V3)
class CatalogClientPactTest {

    private static final Map<String, String> JSON = Map.of("Content-Type", "application/json");

    @Pact(consumer = "order-api")
    RequestResponsePact productoExistente(PactDslWithProvider builder) {
        return builder
                .given("existe el producto 1")
                .uponReceiving("obtener el producto 1")
                .path("/api/products/1")
                .method("GET")
                .willRespondWith()
                .status(200)
                .headers(JSON)
                .body(new PactDslJsonBody()
                        .booleanType("success", true)
                        .object("data")
                        .integerType("id", 1)
                        .stringType("name", "Teclado")
                        .decimalType("price", 10.5)
                        .integerType("stock", 3)
                        .closeObject())
                .toPact();
    }

    @Pact(consumer = "order-api")
    RequestResponsePact productoInexistente(PactDslWithProvider builder) {
        return builder
                .given("no existe el producto 999")
                .uponReceiving("obtener un producto que no existe")
                .path("/api/products/999")
                .method("GET")
                .willRespondWith()
                .status(404)
                .headers(JSON)
                .body(new PactDslJsonBody()
                        .booleanType("success", false)
                        .stringType("message", "Product not found"))
                .toPact();
    }

    @Test
    @PactTestFor(pactMethod = "productoExistente")
    void devuelveElProductoCuandoExiste(MockServer mockServer) {
        var product = client(mockServer).findProduct(1L);

        assertThat(product).hasValueSatisfying(p -> {
            assertThat(p.id()).isEqualTo(1L);
            assertThat(p.name()).isNotBlank();
            assertThat(p.price()).isGreaterThan(BigDecimal.ZERO);
            assertThat(p.stock()).isNotNull();
        });
    }

    @Test
    @PactTestFor(pactMethod = "productoInexistente")
    void devuelveVacioCuandoElProductoNoExiste(MockServer mockServer) {
        assertThat(client(mockServer).findProduct(999L)).isEmpty();
    }

    private static CatalogClient client(MockServer mockServer) {
        return new CatalogClient(RestClient.builder().baseUrl(mockServer.getUrl()).build(),
                CircuitBreaker.ofDefaults("catalog"));
    }
}
