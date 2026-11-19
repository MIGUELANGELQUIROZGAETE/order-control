package com.ordercontrol.exception;

public class InsufficientStockException extends RuntimeException {

    public InsufficientStockException(Long productId, int requested, int available) {
        super("insufficient stock for product " + productId + ": requested " + requested
                + ", available " + available);
    }
}
