package com.activityservice.exception;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class GlobalExceptionHandler {
  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler(ResponseStatusException.class)
  ResponseEntity<ApiErrorResponse> handleResponseStatus(
      ResponseStatusException exception,
      HttpServletRequest request) {
    return ResponseEntity.status(exception.getStatusCode()).body(error(
        exception.getStatusCode().value(),
        exception.getStatusCode().toString(),
        exception.getReason() == null ? "Request failed" : exception.getReason(),
        request));
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<ApiErrorResponse> handleValidation(
      MethodArgumentNotValidException exception,
      HttpServletRequest request) {
    String message = exception.getBindingResult().getFieldErrors().stream()
        .map(fieldError -> fieldError.getField() + ": " + fieldError.getDefaultMessage())
        .distinct()
        .collect(Collectors.joining("; "));
    return ResponseEntity.badRequest().body(error(
        HttpStatus.BAD_REQUEST.value(),
        HttpStatus.BAD_REQUEST.getReasonPhrase(),
        message.isBlank() ? "Request validation failed" : message,
        request));
  }

  @ExceptionHandler({
      HttpMessageNotReadableException.class,
      MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<ApiErrorResponse> handleInvalidRequest(
      Exception exception,
      HttpServletRequest request) {
    log.debug(
        "Invalid activity request path={} exceptionType={}",
        request.getRequestURI(),
        exception.getClass().getName());
    return ResponseEntity.badRequest().body(error(
        HttpStatus.BAD_REQUEST.value(),
        HttpStatus.BAD_REQUEST.getReasonPhrase(),
        "Malformed or invalid request",
        request));
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<ApiErrorResponse> handleUnexpected(
      Exception exception,
      HttpServletRequest request) {
    log.error(
        "Unexpected activity service failure path={} exceptionType={}",
        request.getRequestURI(),
        exception.getClass().getName());
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(error(
        HttpStatus.INTERNAL_SERVER_ERROR.value(),
        HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase(),
        "An unexpected error occurred",
        request));
  }

  private ApiErrorResponse error(
      int status,
      String error,
      String message,
      HttpServletRequest request) {
    return new ApiErrorResponse(Instant.now(), status, error, message, request.getRequestURI());
  }
}
