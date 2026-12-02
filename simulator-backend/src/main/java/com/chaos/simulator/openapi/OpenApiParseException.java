package com.chaos.simulator.openapi;

/** The target's OpenAPI document could not be fetched or understood. */
public class OpenApiParseException extends RuntimeException {

    public OpenApiParseException(String message) {
        super(message);
    }

    public OpenApiParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
