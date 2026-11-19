package com.ordercontrol.exception;

public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(Long id) {
        super("order not found: " + id);
    }
}
