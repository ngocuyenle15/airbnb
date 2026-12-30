package com.listingservice.dto.request;

import jakarta.validation.constraints.NotNull;

public record HostBlockRequest(@NotNull Boolean blocked) {
}
