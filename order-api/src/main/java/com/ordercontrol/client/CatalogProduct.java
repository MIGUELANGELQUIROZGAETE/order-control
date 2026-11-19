package com.ordercontrol.client;

import java.math.BigDecimal;

/** Campos de catalog-api que usa order-api (el resto del contrato se ignora). */
public record CatalogProduct(Long id, String name, BigDecimal price, Integer stock) {
}
