package com.ordercontrol.dto;

/** Formato de error del contrato: {"success": false, "message": "..."}. */
public record ApiError(boolean success, String message) {

    public static ApiError of(String message) {
        return new ApiError(false, message);
    }
}
