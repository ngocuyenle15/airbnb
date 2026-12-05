package com.userservice.dto.request;

import com.userservice.validation.Adult;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record UserUpdateRequestDTO(
    @Pattern(regexp = ".*\\S.*") @Size(max = 100) String firstName,
    @Pattern(regexp = ".*\\S.*") @Size(max = 100) String lastName,
    @Past @Adult LocalDate dateOfBirth,
    @Pattern(regexp = "(?i)^(male|female|other|prefer_not_to_say)?$") String gender,
    @Size(max = 1000) String bio
) {
}
