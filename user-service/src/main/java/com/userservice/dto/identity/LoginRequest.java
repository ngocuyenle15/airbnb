package com.userservice.dto.identity;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class LoginRequest {
    @NotBlank
    @Size(max = 254)
    private String username;

    @NotBlank
    @Size(max = 128)
    private String password;
}
