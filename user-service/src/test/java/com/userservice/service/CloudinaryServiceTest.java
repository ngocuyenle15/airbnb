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
}
