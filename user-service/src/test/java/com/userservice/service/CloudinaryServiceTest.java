package com.userservice.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CloudinaryServiceTest {

    @Test
    void acceptsOnlyApplicationOwnedUploadFolders() {
        assertThat(CloudinaryService.resolveUploadFolder(null))
                .isEqualTo("airbnb/listings/photos");
        assertThat(CloudinaryService.resolveUploadFolder("airbnb/reviews/photos"))
                .isEqualTo("airbnb/reviews/photos");

        assertThatThrownBy(() -> CloudinaryService.resolveUploadFolder("other-user/private"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported");
    }

    @Test
    void validatesImageContentInsteadOfTrustingTheMimeHeader() {
        byte[] png = new byte[] {
                (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        };

        assertThat(CloudinaryService.hasMatchingImageSignature(png, "image/png")).isTrue();
        assertThat(CloudinaryService.hasMatchingImageSignature("<script>".getBytes(), "image/png")).isFalse();
        assertThat(CloudinaryService.hasMatchingImageSignature(png, "image/jpeg")).isFalse();
    }
}
