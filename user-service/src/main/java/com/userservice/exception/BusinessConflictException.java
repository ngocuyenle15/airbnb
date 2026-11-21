package com.userservice.exception;

/** A request that is well-formed but conflicts with current state. Mapped to HTTP 409; message is client-safe. */
public class BusinessConflictException extends RuntimeException {
    public BusinessConflictException(String message) {
        super(message);
    }
}
