package com.bookingservice.dto.request;

import com.bookingservice.entity.ComplaintType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class CreateComplaintRequest {
    @NotNull
    private ComplaintType type;

    @NotBlank
    @Size(max = 2000)
    private String description;

    @Size(max = 10)
    private List<@NotBlank @Size(max = 500)
            @Pattern(regexp = "https://[^\\s]+", message = "Evidence URLs must use HTTPS") String> evidenceUrls;
}
