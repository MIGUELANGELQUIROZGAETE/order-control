package com.ordercontrol.exception;

public class ProductNotFoundException extends RuntimeException {

    public ProductNotFoundException(Long productId) {
        super("product not found: " + productId);
    }
}
