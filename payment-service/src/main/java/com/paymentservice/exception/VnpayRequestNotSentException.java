package com.paymentservice.exception;

/**
 * The VNPAY request certainly never left this service (missing configuration, connection refused,
 * connect timeout, unknown host). Any other failure of a money-moving call is ambiguous: VNPAY may
 * have executed it, so it must not be reported with this type.
 */
public class VnpayRequestNotSentException extends RuntimeException {
    public VnpayRequestNotSentException(String message, Throwable cause) {
        super(message, cause);
    }
}
