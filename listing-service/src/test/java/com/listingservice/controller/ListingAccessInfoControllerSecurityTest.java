package com.listingservice.controller;

import com.listingservice.dto.response.ListingAccessInfoResponse;
import com.listingservice.security.ListingAuthorizationService;
import com.listingservice.service.IListingAccessInfoService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

@SpringJUnitConfig(classes = ListingAccessInfoControllerSecurityTest.TestConfig.class)
class ListingAccessInfoControllerSecurityTest {

    @Configuration
    @EnableMethodSecurity
    static class TestConfig {
        @Bean
        IListingAccessInfoService accessInfoService() {
            return mock(IListingAccessInfoService.class);
        }

        @Bean
        ListingAuthorizationService listingAuthorizationService() {
            return mock(ListingAuthorizationService.class);
        }

        @Bean
        ListingAccessInfoController listingAccessInfoController(IListingAccessInfoService accessInfoService) {
            return new ListingAccessInfoController(accessInfoService);
        }
    }

    @Autowired
    ListingAccessInfoController controller;

    @Autowired
    IListingAccessInfoService accessInfoService;

    @Autowired
    ListingAuthorizationService listingAuthorizationService;

    @Test
    void allowsBookingServiceToReadAccessInfo() {
        reset(accessInfoService, listingAuthorizationService);
        UUID listingId = UUID.randomUUID();
        ListingAccessInfoResponse payload = ListingAccessInfoResponse.builder()
                .listingId(listingId)
                .wifiPassword("wifi-secret")
                .entryCode("1234#")
                .build();
        when(accessInfoService.getAccessInfoByListing(listingId)).thenReturn(payload);
        authenticate("service-account-booking_service", "ROLE_SERVICE_BOOKING");
        try {
            var response = controller.getAccessInfoByListing(listingId);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().getData().getWifiPassword()).isEqualTo("wifi-secret");
            assertThat(response.getBody().getData().getEntryCode()).isEqualTo("1234#");
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void deniesRegularGuestFromReadingAccessInfoDirectly() {
        reset(accessInfoService, listingAuthorizationService);
        UUID listingId = UUID.randomUUID();
        authenticate("guest-1", "ROLE_GUEST");
        try {
            assertThatThrownBy(() -> controller.getAccessInfoByListing(listingId))
                    .isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void deniesBookingServiceFromMutatingAccessInfo() {
        reset(accessInfoService, listingAuthorizationService);
        UUID listingId = UUID.randomUUID();
        authenticate("service-account-booking_service", "ROLE_SERVICE_BOOKING");
        try {
            assertThatThrownBy(() -> controller.deleteAccessInfo(listingId))
                    .isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void authenticate(String subject, String authority) {
        Jwt jwt = new Jwt(
                "token",
                Instant.now(),
                Instant.now().plusSeconds(60),
                Map.of("alg", "none"),
                Map.of("sub", subject)
        );
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority(authority))));
    }
}
