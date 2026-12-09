package com.userservice.dto.request;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

class RequestValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void rejectsMalformedAndUnderageRegistration() {
        RegistrationRequest request = RegistrationRequest.builder()
                .username(" ")
                .password("short")
                .email("not-an-email")
                .firstName(" ")
                .lastName("User")
                .dateOfBirth(LocalDate.now().minusYears(17))
                .build();

        assertThat(validator.validate(request)).hasSizeGreaterThanOrEqualTo(5);
    }

    @Test
    void acceptsValidAdultRegistration() {
        RegistrationRequest request = RegistrationRequest.builder()
                .username("valid-user")
                .password("strong-password")
                .email("user@example.com")
                .firstName("Valid")
                .lastName("User")
                .dateOfBirth(LocalDate.now().minusYears(20))
                .build();

        assertThat(validator.validate(request)).isEmpty();
    }

    @Test
    void capsPublicProfileBatchSize() {
        BatchPublicHostProfileRequest request = new BatchPublicHostProfileRequest(
                Collections.nCopies(101, "user-id")
        );

        assertThat(validator.validate(request)).isNotEmpty();
    }
}
