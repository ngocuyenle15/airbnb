package com.listingservice.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    @Test
    void mapsUnexpectedFailuresToInternalServerError() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        var response = handler.handlingRuntimeException(new IllegalStateException("unexpected"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isFalse();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.UNCATEGORIZED_EXCEPTION.getCode());
    }

    @Test
    void mapsInvalidPathVariableToBadRequest() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        var exception = new MethodArgumentTypeMismatchException(
                "not-a-uuid",
                UUID.class,
                "listingId",
                null,
                new IllegalArgumentException("invalid UUID"));

        var response = handler.handlingInvalidRequest(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isFalse();
        assertThat(response.getBody().getCode()).isEqualTo(ErrorCode.INVALID_REQUEST.getCode());
    }
}
