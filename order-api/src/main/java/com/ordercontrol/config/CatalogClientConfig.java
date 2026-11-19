package com.ordercontrol.config;

import com.ordercontrol.client.CatalogClient;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.http.HttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(CatalogProperties.class)
public class CatalogClientConfig {

    /** Nombre de la instancia en resilience4j.circuitbreaker.instances.* */
    static final String CIRCUIT_BREAKER = "catalog";

    @Bean
    CatalogClient catalogClient(CatalogProperties props, CircuitBreakerRegistry registry) {
        var httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(props.connectTimeout())
                .build();
        var requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(props.readTimeout());

        var restClient = RestClient.builder()
                .baseUrl(props.url())
                .requestFactory(requestFactory)
                .build();
        return new CatalogClient(restClient, registry.circuitBreaker(CIRCUIT_BREAKER));
    }
}
