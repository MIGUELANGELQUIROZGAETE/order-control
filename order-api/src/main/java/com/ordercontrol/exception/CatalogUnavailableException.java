package com.ordercontrol.exception;

/** El catálogo no responde: timeout, error 5xx o circuito abierto. */
public class CatalogUnavailableException extends RuntimeException {

    public CatalogUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
