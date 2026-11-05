package com.userservice.dto.identity;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

class TokenExchangeResponseTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void serializesAccessTokenWithoutExposingRefreshToken() {
        TokenExchangeResponse response = TokenExchangeResponse.builder()
                .accessToken("access-secret")
                .refreshToken("refresh-secret")
                .refreshExpiresIn(3600)
                .build();

        String json = objectMapper.writeValueAsString(response);

        assertThat(json).contains("access-secret");
        assertThat(json).doesNotContain("refresh-secret", "refresh_token");
    }

    @Test
    void stillDeserializesRefreshTokenFromIdentityProvider() {
        TokenExchangeResponse response = objectMapper.readValue(
                "{\"access_token\":\"access-secret\",\"refresh_token\":\"refresh-secret\"}",
                TokenExchangeResponse.class
        );

        assertThat(response.getRefreshToken()).isEqualTo("refresh-secret");
    }
}
