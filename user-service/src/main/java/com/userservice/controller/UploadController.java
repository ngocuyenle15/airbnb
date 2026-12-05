package com.userservice.controller;

import com.userservice.dto.ApiResponse;
import com.userservice.dto.response.ImageUploadResponse;
import com.userservice.service.CloudinaryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.Collection;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/uploads")
@RequiredArgsConstructor
public class UploadController {

    private final CloudinaryService cloudinaryService;

    @PostMapping("/images")
    public ResponseEntity<ApiResponse<ImageUploadResponse>> uploadImage(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "folder", defaultValue = "airbnb/listings/photos") String folder) {
        if ("airbnb/listings/photos".equals(folder == null ? "" : folder.trim())
                && !hasAnyRole(jwt, "HOST", "ROLE_HOST", "ADMIN", "ROLE_ADMIN")) {
            throw new AccessDeniedException("Host or admin role is required to upload listing images");
        }
        ImageUploadResponse uploadedImage = cloudinaryService.uploadImage(file, folder);
        return ResponseEntity.ok(ApiResponse.<ImageUploadResponse>builder()
                .success(true)
                .message("Image uploaded")
                .data(uploadedImage)
                .build());
    }

    @DeleteMapping("/images")
    public ResponseEntity<ApiResponse<Void>> deleteImage(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam("publicId") String publicId) {
        if (!hasAnyRole(jwt, "ADMIN", "ROLE_ADMIN", "HOST", "ROLE_HOST", "SERVICE_RATING", "SERVICE_LISTING")) {
            throw new AccessDeniedException("Not authorized to delete uploaded images");
        }
        cloudinaryService.deleteImage(publicId);
        return ResponseEntity.ok(ApiResponse.<Void>builder()
                .success(true)
                .message("Image deleted")
                .build());
    }

    private static boolean hasAnyRole(Jwt jwt, String... accepted) {
        if (jwt == null) {
            return false;
        }
        Object realmAccess = jwt.getClaim("realm_access");
        Collection<?> roles = realmAccess instanceof Map<?, ?> map
                && map.get("roles") instanceof Collection<?> c ? c : List.of();
        for (String role : accepted) {
            if (roles.contains(role)) {
                return true;
            }
        }
        return false;
    }
}
