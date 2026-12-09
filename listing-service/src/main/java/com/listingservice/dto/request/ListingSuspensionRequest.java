package com.listingservice.dto.request;

import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
public class ListingSuspensionRequest {
    /** Optional: null indicates an indefinite suspension until an admin manually unsuspends the listing. */
    @Future
    private LocalDateTime suspendedUntil;

    @NotBlank
    private String reason;
}
