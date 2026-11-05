package com.activityservice.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record ActivityBatchRequest(
    @NotEmpty
    @Size(max = 100, message = "A batch can contain at most 100 activities")
    List<@Valid ActivityRequest> activities
) {
}

