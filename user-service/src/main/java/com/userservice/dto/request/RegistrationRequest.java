package com.userservice.dto.request;

import com.userservice.validation.Adult;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Size;
import lombok.*;
import lombok.experimental.FieldDefaults;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class RegistrationRequest {
    @NotBlank
    @Size(min = 4, max = 50, message = "Username must be between 4 and 50 characters")
    String username;

    @NotBlank
    @Size(min = 8, max = 128, message = "Password must be between 8 and 128 characters")
    String password;

    @NotBlank
    @Email
    @Size(max = 254)
    String email;

    @NotBlank
    @Size(max = 100)
    String firstName;

    @NotBlank
    @Size(max = 100)
    String lastName;

    @NotNull
    @Past
    @Adult
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
    LocalDate dateOfBirth;
}
