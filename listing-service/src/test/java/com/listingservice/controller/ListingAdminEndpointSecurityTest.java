package com.listingservice.controller;

import com.listingservice.dto.request.HostBlockRequest;
import com.listingservice.dto.request.ListingUnsuspensionRequest;
import com.listingservice.service.IListingService;
import com.listingservice.service.Impl.ListingDetailService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@SpringJUnitConfig(classes = ListingAdminEndpointSecurityTest.TestConfig.class)
class ListingAdminEndpointSecurityTest {

    @Configuration
    @EnableMethodSecurity
    static class TestConfig {
        @Bean
        IListingService listingService() {
            return mock(IListingService.class);
        }

        @Bean
        ListingDetailController controller(IListingService listingService) {
            return new ListingDetailController(listingService, mock(ListingDetailService.class), mock(JwtDecoder.class));
        }
    }

    @Autowired
    ListingDetailController controller;
    @Autowired
    IListingService listingService;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void loginAs(String authority) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("user", null, authority));
    }

    @Test
    void bookingServiceTokenMayUnsuspendButAHostMayNot() {
        UUID listingId = UUID.randomUUID();
        ListingUnsuspensionRequest request = new ListingUnsuspensionRequest();
        loginAs("ROLE_SERVICE_BOOKING");

        controller.unsuspendListing(listingId, request);

        verify(listingService).unsuspendListing(listingId, request);
        loginAs("ROLE_HOST");
        assertThatThrownBy(() -> controller.unsuspendListing(listingId, request))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void onlyAnAdminMayBlockAHost() {
        loginAs("ROLE_ADMIN");
        controller.setHostBlocked("host-1", new HostBlockRequest(true));
        verify(listingService).setHostBlocked("host-1", true);

        for (String authority : new String[]{"ROLE_HOST", "ROLE_SERVICE_BOOKING"}) {
            loginAs(authority);
            assertThatThrownBy(() -> controller.setHostBlocked("host-1", new HostBlockRequest(false)))
                    .isInstanceOf(AccessDeniedException.class);
        }
    }
}
