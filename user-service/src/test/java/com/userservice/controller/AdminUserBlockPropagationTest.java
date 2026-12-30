package com.userservice.controller;

import com.userservice.repository.ListingServiceClient;
import com.userservice.service.HostListingBlockService;
import com.userservice.service.UserService;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** USER-03: blocking an account must also take its listings down. */
class AdminUserBlockPropagationTest {

    private final UserService userService = mock(UserService.class);
    private final ListingServiceClient listingClient = mock(ListingServiceClient.class);
    private final AdminUserController controller =
            new AdminUserController(userService, new HostListingBlockService(listingClient));

    @Test
    void blockAndUnblockReachListingServiceWithTheAdminsToken() {
        assertThat(controller.blockUser(jwt("ADMIN"), "host-1").getStatusCode().value()).isEqualTo(200);
        assertThat(controller.unblockUser(jwt("ADMIN"), "host-1").getStatusCode().value()).isEqualTo(200);

        InOrder order = inOrder(userService, listingClient);
        order.verify(userService).setAdminUserBlocked("host-1", true, "admin-1");
        order.verify(listingClient).setHostBlocked("Bearer admin-token", "host-1", Map.of("blocked", true));
        order.verify(userService).setAdminUserBlocked("host-1", false, "admin-1");
        order.verify(listingClient).setHostBlocked("Bearer admin-token", "host-1", Map.of("blocked", false));
    }

    @Test
    void listingFailureIsReportedKeepsTheBlockAndCanBeRetried() {
        doThrow(new RuntimeException("listing down")).doNothing()
                .when(listingClient).setHostBlocked(anyString(), anyString(), any());

        var failed = controller.blockUser(jwt("ADMIN"), "host-1");
        assertThat(failed.getStatusCode().value()).isEqualTo(502);
        assertThat(failed.getBody().isSuccess()).isFalse();
        assertThat(failed.getBody().getMessage()).contains("Block the user again");
        verify(userService, never()).setAdminUserBlocked("host-1", false, "admin-1");

        assertThat(controller.blockUser(jwt("ADMIN"), "host-1").getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void listingsAreUntouchedWhenTheAccountWasNotBlocked() {
        assertThatThrownBy(() -> controller.blockUser(jwt("HOST"), "host-1"))
                .isInstanceOf(ResponseStatusException.class);
        doThrow(new IllegalStateException("keycloak down"))
                .when(userService).setAdminUserBlocked(anyString(), anyBoolean(), anyString());
        assertThatThrownBy(() -> controller.blockUser(jwt("ADMIN"), "host-1"))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(listingClient);
    }

    private static Jwt jwt(String role) {
        return Jwt.withTokenValue("admin-token").header("alg", "none").subject("admin-1")
                .claim("realm_access", Map.of("roles", List.of(role))).build();
    }
}
