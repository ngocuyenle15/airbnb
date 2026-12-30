package com.userservice.controller;

import com.userservice.dto.ApiResponse;
import com.userservice.dto.response.AdminUserResponseDTO;
import com.userservice.service.HostListingBlockService;
import com.userservice.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/users")
public class AdminUserController {
  private final UserService userService;
  private final HostListingBlockService hostListingBlockService;

  @GetMapping
  public ResponseEntity<ApiResponse<Page<AdminUserResponseDTO>>> getAdminUsers(
      @AuthenticationPrincipal Jwt jwt,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "ALL") String role
  ) {
    if (!hasRealmRole(jwt, "ADMIN")) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin role required");
    }

    int safePage = Math.max(page, 0);
    int safeSize = Math.min(Math.max(size, 1), 100);

    return ResponseEntity.ok(ApiResponse.<Page<AdminUserResponseDTO>>builder()
        .success(true)
        .message("Admin users retrieved")
        .data(userService.getAdminUsers(safePage, safeSize, role))
        .build());
  }

  @PutMapping("/{keycloakUserId}/block")
  public ResponseEntity<ApiResponse<Void>> blockUser(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable String keycloakUserId
  ) {
    if (!hasRealmRole(jwt, "ADMIN")) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin role required");
    }
    try {
      userService.setAdminUserBlocked(keycloakUserId, true, jwt.getSubject());
    } catch (IllegalArgumentException exception) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
    }
    if (!hostListingBlockService.propagate(jwt.getTokenValue(), keycloakUserId, true)) {
      return listingsNotUpdated(
          "The account was blocked, but its listings could not be hidden. Block the user again to retry.");
    }

    return ResponseEntity.ok(ApiResponse.<Void>builder()
        .success(true)
        .message("User blocked")
        .build());
  }

  @PutMapping("/sync-keycloak")
  public ResponseEntity<ApiResponse<Integer>> syncKeycloakUserCache(
      @AuthenticationPrincipal Jwt jwt
  ) {
    if (!hasRealmRole(jwt, "ADMIN")) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin role required");
    }

    int updated = userService.syncAdminUserCacheFromKeycloak();

    return ResponseEntity.ok(ApiResponse.<Integer>builder()
        .success(true)
        .message("Admin user cache synced")
        .data(updated)
        .build());
  }

  @PutMapping("/{keycloakUserId}/unblock")
  public ResponseEntity<ApiResponse<Void>> unblockUser(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable String keycloakUserId
  ) {
    if (!hasRealmRole(jwt, "ADMIN")) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin role required");
    }
    userService.setAdminUserBlocked(keycloakUserId, false, jwt.getSubject());
    if (!hostListingBlockService.propagate(jwt.getTokenValue(), keycloakUserId, false)) {
      return listingsNotUpdated(
          "The account was unblocked, but its listings could not be restored. Unblock the user again to retry.");
    }

    return ResponseEntity.ok(ApiResponse.<Void>builder()
        .success(true)
        .message("User unblocked")
        .build());
  }

  @GetMapping("/internal/admin-ids")
  public ResponseEntity<ApiResponse<List<String>>> getActiveAdminIds(@AuthenticationPrincipal Jwt jwt) {
    if (!hasAnyRealmRole(jwt, "ADMIN", "ROLE_ADMIN", "SERVICE_NOTIFICATION", "SERVICE_BOOKING", "SERVICE_PAYMENT")) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Service or admin role required");
    }
    return ResponseEntity.ok(ApiResponse.<List<String>>builder()
        .success(true)
        .message("Active admin IDs retrieved")
        .data(userService.getActiveAdminKeycloakIds())
        .build());
  }

  private static ResponseEntity<ApiResponse<Void>> listingsNotUpdated(String message) {
    return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(ApiResponse.<Void>builder()
        .success(false)
        .message(message)
        .build());
  }

  private boolean hasRealmRole(Jwt jwt, String role) {
    if ("ADMIN".equals(role)) {
      return hasAnyRealmRole(jwt, "ADMIN", "ROLE_ADMIN");
    }
    return hasAnyRealmRole(jwt, role);
  }

  private boolean hasAnyRealmRole(Jwt jwt, String... acceptedRoles) {
    if (jwt == null) {
      return false;
    }

    Object realmAccess = jwt.getClaims().get("realm_access");
    if (!(realmAccess instanceof Map<?, ?> access)) {
      return false;
    }

    Object roles = access.get("roles");
    if (!(roles instanceof java.util.Collection<?> roleCollection)) {
      return false;
    }
    for (String candidate : acceptedRoles) {
      if (roleCollection.contains(candidate)) {
        return true;
      }
    }
    return false;
  }
}
