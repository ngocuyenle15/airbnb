package com.notificationservice.service;

/** The event itself is unusable (bad JSON, no template...), so retrying it can never succeed. */
public class InvalidEventException extends RuntimeException {
    public InvalidEventException(String message) {
        super(message);
    }

    public InvalidEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
