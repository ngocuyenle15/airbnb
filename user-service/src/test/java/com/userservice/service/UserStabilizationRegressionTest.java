package com.userservice.service;

import com.userservice.controller.UploadController;
import com.userservice.dto.request.HostPayoutAccountRequest;
import com.userservice.entity.HostPayoutAccount;
import com.userservice.entity.HostPayoutAccountStatus;
import com.userservice.entity.User;
import com.userservice.repository.HostPayoutAccountRepository;
import com.userservice.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserStabilizationRegressionTest {

    @Mock private CloudinaryService cloudinaryService;
    @Mock private HostPayoutAccountRepository payoutAccountRepository;
    @Mock private UserRepository userRepository;
    @Mock private PayoutAccountCrypto crypto;
    @Mock private UserService userService;

    @Test
    void guestCannotBypassListingUploadGuardWithBlankFolder() {
        UploadController controller = new UploadController(cloudinaryService);
        Jwt guestJwt = jwtWithRoles("USER");
        MockMultipartFile file = new MockMultipartFile("file", "a.jpg", "image/jpeg", new byte[]{1, 2, 3});

        assertThatThrownBy(() -> controller.uploadImage(guestJwt, file, ""))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void hostCannotDeleteArbitraryCloudinaryImagesAndServiceRoleIsFolderScoped() {
        UploadController controller = new UploadController(cloudinaryService);
        Jwt hostJwt = jwtWithRoles("HOST");
        assertThatThrownBy(() -> controller.deleteImage(hostJwt, "airbnb/listings/photos/other-host"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.deleteImage(hostJwt, "airbnb/reviews/photos/guest-review"))
                .isInstanceOf(AccessDeniedException.class);

        Jwt serviceBookingJwt = jwtWithRoles("SERVICE_BOOKING");
        controller.deleteImage(serviceBookingJwt, "airbnb/reviews/photos/guest-review");
        verify(cloudinaryService).deleteImage("airbnb/reviews/photos/guest-review");

        assertThatThrownBy(() -> controller.deleteImage(serviceBookingJwt, "airbnb/listings/photos/listing-1"))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void createPayoutAccountFlushesExistingDefaultsBeforeInsertingNewDefault() {
        UUID hostId = UUID.randomUUID();
        User host = new User();
        host.setKeycloakUserId(hostId.toString());
        HostPayoutAccount existingPending = HostPayoutAccount.builder()
                .id(UUID.randomUUID())
                .hostId(hostId)
                .defaultAccount(true)
                .status(HostPayoutAccountStatus.PENDING_VERIFICATION)
                .build();

        when(userRepository.findByKeycloakUserIdForUpdate(hostId.toString())).thenReturn(Optional.of(host));
        when(payoutAccountRepository.findByHostIdOrderByCreatedAtDesc(hostId)).thenReturn(List.of(existingPending));
        when(crypto.encrypt("1234567890")).thenReturn("enc-1234567890");
        when(payoutAccountRepository.save(any(HostPayoutAccount.class))).thenAnswer(inv -> {
            HostPayoutAccount a = inv.getArgument(0);
            a.setId(UUID.randomUUID());
            return a;
        });

        HostPayoutAccountService service = new HostPayoutAccountService(
                payoutAccountRepository, userRepository, crypto, userService);
        service.create(hostId.toString(), new HostPayoutAccountRequest(
                "VCB", "Vietcombank", "1234567890", "NGUYEN VAN A", true));

        InOrder order = inOrder(payoutAccountRepository);
        order.verify(payoutAccountRepository).saveAll(List.of(existingPending));
        order.verify(payoutAccountRepository).flush();
        order.verify(payoutAccountRepository).save(any(HostPayoutAccount.class));
    }

    private Jwt jwtWithRoles(String... roles) {
        return new Jwt(
                "token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of("alg", "none"),
                Map.of("sub", UUID.randomUUID().toString(), "realm_access", Map.of("roles", List.of(roles)))
        );
    }
}
