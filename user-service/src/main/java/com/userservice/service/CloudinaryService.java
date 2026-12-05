package com.userservice.service;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import com.userservice.dto.response.ImageUploadResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CloudinaryService {
    private static final long MAX_IMAGE_SIZE_BYTES = 5 * 1024 * 1024;
    private static final List<String> ALLOWED_IMAGE_TYPES = List.of("image/jpeg", "image/png", "image/webp");
    private static final String DEFAULT_UPLOAD_FOLDER = "airbnb/listings/photos";
    private static final Set<String> ALLOWED_UPLOAD_FOLDERS = Set.of(
            DEFAULT_UPLOAD_FOLDER,
            "airbnb/reviews/photos"
    );

    private final Cloudinary cloudinary;
    private final Environment environment;

    public String uploadAvatar(MultipartFile file, String userId) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Avatar file is required");
        }
        validateImageFile(file);
        validateCloudinaryConfiguration();

        try {
            Map<?, ?> uploadResult = cloudinary.uploader().upload(
                    file.getBytes(),
                    ObjectUtils.asMap(
                            "folder", "airbnb/users/avatars",
                            "public_id", "user-" + userId,
                            "overwrite", true,
                            "resource_type", "image"
                    )
            );

            Object secureUrl = uploadResult.get("secure_url");
            if (secureUrl == null) {
                throw new RuntimeException("Cloudinary upload did not return secure_url");
            }

            return secureUrl.toString();
        } catch (IOException exception) {
            throw new RuntimeException("Failed to upload avatar to Cloudinary", exception);
        }
    }

    public ImageUploadResponse uploadImage(MultipartFile file, String folder) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Image file is required");
        }
        validateImageFile(file);
        validateCloudinaryConfiguration();

        try {
            Map<?, ?> uploadResult = cloudinary.uploader().upload(
                    file.getBytes(),
                    ObjectUtils.asMap(
                            "folder", resolveUploadFolder(folder),
                            "public_id", UUID.randomUUID().toString(),
                            "resource_type", "image"
                    )
            );

            Object secureUrl = uploadResult.get("secure_url");
            if (secureUrl == null) {
                throw new RuntimeException("Cloudinary upload did not return secure_url");
            }
            Object publicId = uploadResult.get("public_id");

            return new ImageUploadResponse(secureUrl.toString(), publicId != null ? publicId.toString() : null);
        } catch (IOException exception) {
            throw new RuntimeException("Failed to upload image to Cloudinary", exception);
        }
    }

    public void deleteImage(String publicId) {
        if (publicId == null || publicId.isBlank()) {
            throw new IllegalArgumentException("publicId is required");
        }
        String normalized = publicId.trim();
        boolean allowedPrefix = ALLOWED_UPLOAD_FOLDERS.stream()
                .anyMatch(folder -> normalized.startsWith(folder + "/"));
        if (!allowedPrefix || normalized.contains("..")) {
            throw new IllegalArgumentException("Unsupported image publicId folder");
        }
        validateCloudinaryConfiguration();
        try {
            cloudinary.uploader().destroy(
                    normalized,
                    ObjectUtils.asMap("resource_type", "image", "invalidate", true)
            );
        } catch (IOException exception) {
            throw new RuntimeException("Failed to delete image from Cloudinary", exception);
        }
    }

    public static String resolveUploadFolder(String folder) {
        String requestedFolder = folder == null || folder.isBlank()
                ? DEFAULT_UPLOAD_FOLDER
                : folder.trim();
        if (!ALLOWED_UPLOAD_FOLDERS.contains(requestedFolder)) {
            throw new IllegalArgumentException("Unsupported image upload folder");
        }
        return requestedFolder;
    }

    private void validateImageFile(MultipartFile file) {
        if (file.getSize() > MAX_IMAGE_SIZE_BYTES) {
            throw new IllegalArgumentException("Image file must be no larger than 5MB");
        }

        String contentType = file.getContentType();
        String normalizedContentType = contentType == null ? null : contentType.toLowerCase();
        if (normalizedContentType == null || !ALLOWED_IMAGE_TYPES.contains(normalizedContentType)) {
            throw new IllegalArgumentException("Only JPG, PNG, and WebP images are supported");
        }

        try {
            if (!hasMatchingImageSignature(file.getBytes(), normalizedContentType)) {
                throw new IllegalArgumentException("Image content does not match its declared type");
            }
        } catch (IOException exception) {
            throw new RuntimeException("Failed to inspect uploaded image", exception);
        }
    }

    static boolean hasMatchingImageSignature(byte[] bytes, String contentType) {
        if (bytes == null || contentType == null) {
            return false;
        }

        return switch (contentType) {
            case "image/jpeg" -> bytes.length >= 3
                    && unsigned(bytes[0]) == 0xFF
                    && unsigned(bytes[1]) == 0xD8
                    && unsigned(bytes[2]) == 0xFF;
            case "image/png" -> bytes.length >= 8
                    && unsigned(bytes[0]) == 0x89
                    && bytes[1] == 0x50
                    && bytes[2] == 0x4E
                    && bytes[3] == 0x47
                    && bytes[4] == 0x0D
                    && bytes[5] == 0x0A
                    && bytes[6] == 0x1A
                    && bytes[7] == 0x0A;
            case "image/webp" -> bytes.length >= 12
                    && bytes[0] == 'R'
                    && bytes[1] == 'I'
                    && bytes[2] == 'F'
                    && bytes[3] == 'F'
                    && bytes[8] == 'W'
                    && bytes[9] == 'E'
                    && bytes[10] == 'B'
                    && bytes[11] == 'P';
            default -> false;
        };
    }

    private static int unsigned(byte value) {
        return value & 0xFF;
    }

    private void validateCloudinaryConfiguration() {
        validateRequired("CLOUDINARY_CLOUD_NAME", "cloudinary.cloud-name");
        validateRequired("CLOUDINARY_API_KEY", "cloudinary.api-key");
        validateRequired("CLOUDINARY_API_SECRET", "cloudinary.api-secret");
    }

    private void validateRequired(String environmentVariable, String propertyName) {
        if (!StringUtils.hasText(environment.getProperty(propertyName))) {
            throw new RuntimeException(environmentVariable + " is required for Cloudinary uploads");
        }
    }
}
