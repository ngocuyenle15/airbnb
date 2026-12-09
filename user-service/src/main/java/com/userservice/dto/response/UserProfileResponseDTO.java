package com.userservice.dto.response;

import java.time.LocalDate;
import java.util.UUID;

public record UserProfileResponseDTO(
    UUID userId,
    String fullName,
    String firstName,
    String lastName,
    LocalDate dateOfBirth,
    String gender,
    String bio,
    String avatarUrl,
    boolean isHost
) {
}
