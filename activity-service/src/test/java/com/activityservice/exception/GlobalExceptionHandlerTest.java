package com.activityservice.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

  private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

  @Test
  void preservesAuthorizationFailures() {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/recommendations/users/other");

    var response = handler.handleResponseStatus(
        new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot read another user's recommendations"),
        request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().message()).isEqualTo("Cannot read another user's recommendations");
  }

  @Test
  void concealsUnexpectedFailureDetails() {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/activities");

    var response = handler.handleUnexpected(new RuntimeException("sensitive database detail"), request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().message()).isEqualTo("An unexpected error occurred");
  }

  @Test
  void mapsMalformedJsonToBadRequest() {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/activities");
    var exception = new HttpMessageNotReadableException(
        "Malformed JSON",
        new MockHttpInputMessage(new byte[0]));

    var response = handler.handleInvalidRequest(exception, request);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().message()).isEqualTo("Malformed or invalid request");
  }
}
