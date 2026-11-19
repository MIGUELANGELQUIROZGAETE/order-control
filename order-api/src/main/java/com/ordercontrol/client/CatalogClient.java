package com.ordercontrol.client;

import com.ordercontrol.exception.CatalogUnavailableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.util.Optional;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Cliente de catalog-api (GET /api/products/{id}) protegido con circuit breaker.
 * Los timeouts de conexión y lectura se configuran en el RestClient (ver CatalogClientConfig).
 */
public class CatalogClient {

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;

    public CatalogClient(RestClient restClient, CircuitBreaker circuitBreaker) {
        this.restClient = restClient;
        this.circuitBreaker = circuitBreaker;
    }

    /**
     * @return el producto, o vacío si el catálogo responde 404 (no cuenta como falla del servicio)
     * @throws CatalogUnavailableException por timeout, error 5xx o circuito abierto
     */
    public Optional<CatalogProduct> findProduct(Long id) {
        try {
            return circuitBreaker.executeSupplier(() -> fetch(id));
        } catch (CallNotPermittedException e) {
            throw new CatalogUnavailableException("circuit breaker open", e);
        } catch (RestClientException e) {
            throw new CatalogUnavailableException("catalog call failed: " + e.getMessage(), e);
        }
    }

    private Optional<CatalogProduct> fetch(Long id) {
        try {
            var body = restClient.get()
                    .uri("/api/products/{id}", id)
                    .retrieve()
                    .body(CatalogResponse.class);
            return Optional.ofNullable(body).map(CatalogResponse::data);
        } catch (HttpClientErrorException.NotFound e) {
            return Optional.empty();
        }
    }

    /** Envoltorio del contrato del catálogo: {"success", "message", "data"}. */
    record CatalogResponse(boolean success, String message, CatalogProduct data) {
    }
}
