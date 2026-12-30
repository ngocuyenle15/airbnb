package com.userservice.controller;

import com.userservice.dto.ApiResponse;
import com.userservice.dto.identity.LoginRequest;
import com.userservice.dto.identity.TokenExchangeResponse;
import com.userservice.dto.request.RegistrationRequest;
import com.userservice.dto.request.UserUpdateRequestDTO;
import com.userservice.dto.response.UserProfileResponseDTO;
import com.userservice.exception.ResourceNotFoundException;
import com.userservice.service.PublicProfileService;
import com.userservice.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import jakarta.validation.Valid;

@RestController
@RequiredArgsConstructor
@RequestMapping("/auth")
@Slf4j
public class UserController {
    private final UserService userService;
    private final PublicProfileService publicProfileService;

    @Value("${APP_COOKIE_SECURE:false}")
    private boolean refreshCookieSecure;

    @Value("${APP_COOKIE_SAME_SITE:Lax}")
    private String refreshCookieSameSite;

    @Value("${APP_COOKIE_PATH:/api/v1/users/auth}")
    private String refreshCookiePath;

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<UserProfileResponseDTO>> register(@Valid @RequestBody RegistrationRequest request) {
        var response = userService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.<UserProfileResponseDTO>builder()
                    .success(true)
                    .message("Create successful")
                    .data(response)
                    .build());
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<TokenExchangeResponse>> login(@Valid @RequestBody LoginRequest request) {
        var response = userService.login(request);
        ResponseCookie cookie = refreshTokenCookie(response.getRefreshToken(), response.getRefreshExpiresIn());

        return ResponseEntity.status(HttpStatus.OK)
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(ApiResponse.<TokenExchangeResponse>builder()
                        .success(true)
                        .message("Login successful")
                        .data(response)
                        .build());
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<TokenExchangeResponse>> refreshToken(
            @CookieValue(value = "refresh_token", required = false) String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            return ResponseEntity.noContent().build();
        }
        TokenExchangeResponse tokenExchangeResponse = userService.refreshToken(refreshToken);
        ResponseCookie cookie = refreshTokenCookie(
                tokenExchangeResponse.getRefreshToken(),
                tokenExchangeResponse.getRefreshExpiresIn()
        );

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(ApiResponse.<TokenExchangeResponse>builder()
                .success(true)
                .message("refresh success")
                .data(tokenExchangeResponse)
                .build());
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(
            @CookieValue(value = "refresh_token", required = false) String refreshToken) {
        try {
            userService.logout(refreshToken);
        } catch (RuntimeException exception) {
            log.warn("Failed to revoke refresh token during logout", exception);
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookie("", 0).toString())
                .body(ApiResponse.<Void>builder()
                        .success(true)
                        .message("Logout successful")
                        .build());
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<UserProfileResponseDTO>> getMe(
            @AuthenticationPrincipal Jwt jwt) {
        UserProfileResponseDTO response;
        try {
            response = userService.getMe(jwt.getSubject());
        } catch (ResourceNotFoundException missingProfile) {
            // Identity exists in Keycloak but registration never saved its profile: heal it here.
            response = userService.provisionMissingProfile(jwt);
        }
        return ResponseEntity.ok(ApiResponse.<UserProfileResponseDTO>builder()
                .success(true)
                .message("User profile fetched")
                .data(response)
                .build());
        }

    @PutMapping("/me")
    public ResponseEntity<ApiResponse<UserProfileResponseDTO>> updateMe(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UserUpdateRequestDTO request) {
        var response = userService.updateMe(jwt.getSubject(), request);
        return ResponseEntity.ok(ApiResponse.<UserProfileResponseDTO>builder()
                .success(true)
                .message("User profile updated")
                .data(response)
                .build());
    }

    @PostMapping("/me/avatar")
    public ResponseEntity<ApiResponse<UserProfileResponseDTO>> updateAvatar(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam("file") MultipartFile file) {
        var response = userService.updateAvatar(jwt.getSubject(), file);
        return ResponseEntity.ok(ApiResponse.<UserProfileResponseDTO>builder()
                .success(true)
                .message("Avatar updated")
                .data(response)
                .build());
    }

    private ResponseCookie refreshTokenCookie(String value, long maxAgeSeconds) {
        return ResponseCookie.from("refresh_token", value)
                .httpOnly(true)
                .secure(refreshCookieSecure)
                .path(refreshCookiePath)
                .maxAge(maxAgeSeconds)
                .sameSite(refreshCookieSameSite)
                .build();
    }
}
