package com.ratingservice.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

  private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

  @Test
  void preservesExplicitBusinessStatusAndMessage() {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ratings/missing");

    var response = handler.handleResponseStatus(
        new ResponseStatusException(HttpStatus.NOT_FOUND, "Rating not found"), request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().message()).isEqualTo("Rating not found");
    assertThat(response.getBody().path()).isEqualTo("/ratings/missing");
  }

  @Test
  void concealsUnexpectedExceptionDetails() {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/ratings");

    var response = handler.handleUnexpected(new RuntimeException("database password leaked"), request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().message()).isEqualTo("An unexpected error occurred");
  }
}
