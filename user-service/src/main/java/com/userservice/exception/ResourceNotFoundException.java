package com.userservice.exception;

/** Mapped to HTTP 404 by {@link GlobalExceptionHandler}. The message is safe to show to clients. */
public class ResourceNotFoundException extends RuntimeException {
    public ResourceNotFoundException(String message) {
        super(message);
    }
}
