package com.bookingservice.exception;

import org.springframework.http.HttpStatus;

/**
 * The PENDING_PAYMENT hold ran out before payment was confirmed. Answers 409 like any conflict, but
 * callers list it in {@code noRollbackFor} so the EXPIRED transition written in the same
 * transaction is still committed.
 */
public class HoldExpiredException extends BusinessException {
    public HoldExpiredException(String message) {
        super(HttpStatus.CONFLICT, "CONFLICT", message);
    }
}
