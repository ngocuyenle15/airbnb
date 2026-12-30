package com.userservice.service;

import com.event.dto.NotificationEvent;
import com.userservice.dto.identity.*;
import com.userservice.dto.projection.AdminUserRow;
import com.userservice.dto.request.RegistrationRequest;
import com.userservice.dto.request.UserUpdateRequestDTO;
import com.userservice.dto.response.AdminUserResponseDTO;
import com.userservice.dto.response.UserProfileResponseDTO;
import com.userservice.entity.User;
import com.userservice.entity.UserRole;
import com.userservice.exception.ResourceNotFoundException;
import com.userservice.mapper.UserMapper;
import com.userservice.repository.*;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import feign.FeignException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.text.ParseException;
import java.time.Instant;
import java.util.*;

//business logic
@Slf4j
@Service
public class UserService {
  private static final int KEYCLOAK_SYNC_PAGE_SIZE = 500;

  private final UserRepository userRepository;
  private final HostProfileRepository hostProfileRepository;
  private final IdentityClient identityClient;
  private final UserMapper userMapper;
  private final CloudinaryService cloudinaryService;
  private final KafkaTemplate<String, byte[]> kafkaTemplate;
  private final ObjectMapper objectMapper;
  private final TransactionTemplate transactionTemplate;

  public UserService(
      UserRepository userRepository,
      HostProfileRepository hostProfileRepository,
      IdentityClient identityClient,
      UserMapper userMapper,
      CloudinaryService cloudinaryService,
      KafkaTemplate<String, byte[]> kafkaTemplate,
      ObjectMapper objectMapper
  ) {
    this(userRepository, hostProfileRepository, identityClient, userMapper,
        cloudinaryService, kafkaTemplate, objectMapper, null);
  }

  @Autowired
  public UserService(
      UserRepository userRepository,
      HostProfileRepository hostProfileRepository,
      IdentityClient identityClient,
      UserMapper userMapper,
      CloudinaryService cloudinaryService,
      KafkaTemplate<String, byte[]> kafkaTemplate,
      ObjectMapper objectMapper,
      TransactionTemplate transactionTemplate
  ) {
    this.userRepository = userRepository;
    this.hostProfileRepository = hostProfileRepository;
    this.identityClient = identityClient;
    this.userMapper = userMapper;
    this.cloudinaryService = cloudinaryService;
    this.kafkaTemplate = kafkaTemplate;
    this.objectMapper = objectMapper;
    this.transactionTemplate = transactionTemplate;
  }

  @Value("${idp.client-id}")
  String clientId;

  @Value("${idp.client-secret}")
  String clientSecret;

  @Value("${app.frontend-url}")
  String frontendUrl;

  @Transactional(readOnly = true)
  public UserProfileResponseDTO getMe(String keycloakUserId) {
    User user = getUserByKeycloakUserId(keycloakUserId);
    return toUserProfileResponse(user);
  }

  @Transactional(readOnly = true)
  public Page<AdminUserResponseDTO> getAdminUsers(int page, int size, String role) {
    String normalizedRole = normalizeAdminRoleFilter(role);
    Pageable pageable = PageRequest.of(page, size);
    Page<AdminUserRow> users = switch (normalizedRole) {
      case "ADMIN" -> userRepository.findAdminUserRowsByRole(UserRole.ADMIN, pageable);
      case "HOST" -> userRepository.findAdminUserRowsByRole(UserRole.HOST, pageable);
      case "USER" -> userRepository.findAdminUserRowsByRoleOrNull(UserRole.USER, pageable);
      default -> userRepository.findAdminUserRows(pageable);
    };

    return users.map(this::toAdminUserResponse);
  }

  @Transactional(readOnly = true)
  public List<String> getActiveAdminKeycloakIds() {
    return userRepository.findActiveKeycloakUserIdsByAccountRole(UserRole.ADMIN);
  }

  public int syncAdminUserCacheFromKeycloak() {
    return syncKeycloakUserCacheFromKeycloak();
  }

  private int syncKeycloakUserCacheFromKeycloak() {
    // Perform Keycloak HTTP calls outside any DB transaction so Hikari pool (size=3) is never held during I/O.
    String bearerToken = getClientBearerToken();
    RoleMemberships roleMemberships = getRoleMemberships(bearerToken);
    if (transactionTemplate != null) {
      Integer updated = transactionTemplate.execute(status -> applyRoleMembershipsInDb(roleMemberships));
      return updated == null ? 0 : updated;
    }
    return applyRoleMembershipsInDb(roleMemberships);
  }

  private int applyRoleMembershipsInDb(RoleMemberships roleMemberships) {
    List<User> users = userRepository.findAll();
    List<User> changedUsers = new ArrayList<>();

    for (User user : users) {
      UserRole role = getCachedRoleFromMemberships(user.getKeycloakUserId(), roleMemberships);
      Boolean enabled = roleMemberships.enabledById().getOrDefault(
          user.getKeycloakUserId(),
          user.getAccountEnabled() != null ? user.getAccountEnabled() : Boolean.TRUE
      );

      if (user.getAccountRole() != role || !Objects.equals(user.getAccountEnabled(), enabled)) {
        user.setAccountRole(role);
        user.setAccountEnabled(enabled);
        changedUsers.add(user);
      }
    }

    if (!changedUsers.isEmpty()) {
      userRepository.saveAll(changedUsers);
    }

    return changedUsers.size();
  }

  private RoleMemberships getRoleMemberships(String bearerToken) {
    return new RoleMemberships(
        getKeycloakUserIdsByRole(bearerToken, "ADMIN"),
        getKeycloakUserIdsByRole(bearerToken, "HOST"),
        getKeycloakEnabledById(bearerToken)
    );
  }

  private Set<String> getKeycloakUserIdsByRole(String bearerToken, String role) {
    Set<String> result = new HashSet<>();
    int first = 0;
    while (true) {
      List<KeycloakUserResponse> page = identityClient.getUsersByRealmRole(bearerToken, role, first, KEYCLOAK_SYNC_PAGE_SIZE);
      if (page == null || page.isEmpty()) {
        break;
      }
      for (KeycloakUserResponse user : page) {
        if (user.getId() != null && !user.getId().isBlank()) {
          result.add(user.getId());
        }
      }
      if (page.size() < KEYCLOAK_SYNC_PAGE_SIZE) {
        break;
      }
      first += page.size();
    }
    return result;
  }

  private UserRole getCachedRoleFromMemberships(String keycloakUserId, RoleMemberships roleMemberships) {
    if (keycloakUserId == null || keycloakUserId.isBlank()) {
      return UserRole.USER;
    }

    if (roleMemberships.adminIds().contains(keycloakUserId)) {
      return UserRole.ADMIN;
    }
    if (roleMemberships.hostIds().contains(keycloakUserId)) {
      return UserRole.HOST;
    }

    return UserRole.USER;
  }

  private List<String> getRolesFromCachedRole(UserRole role) {
    UserRole safeRole = role != null ? role : UserRole.USER;
    return List.of(safeRole.name());
  }

  private Map<String, Boolean> getKeycloakEnabledById(String bearerToken) {
    Map<String, Boolean> result = new HashMap<>();
    int first = 0;
    while (true) {
      List<KeycloakUserResponse> page = identityClient.getUsers(bearerToken, first, KEYCLOAK_SYNC_PAGE_SIZE);
      if (page == null || page.isEmpty()) {
        break;
      }
      for (KeycloakUserResponse user : page) {
        if (user.getId() != null && !user.getId().isBlank() && user.getEnabled() != null) {
          result.putIfAbsent(user.getId(), user.getEnabled());
        }
      }
      if (page.size() < KEYCLOAK_SYNC_PAGE_SIZE) {
        break;
      }
      first += page.size();
    }
    return result;
  }

  private record RoleMemberships(Set<String> adminIds, Set<String> hostIds, Map<String, Boolean> enabledById) {
  }

  public void setAdminUserBlocked(String keycloakUserId, boolean blocked, String adminKeycloakUserId) {
    if (keycloakUserId == null || keycloakUserId.isBlank()) {
      throw new IllegalArgumentException("keycloakUserId is required");
    }
    if (keycloakUserId.equals(adminKeycloakUserId) && blocked) {
      throw new IllegalArgumentException("Admin cannot block their own account");
    }

    User targetUser = userRepository.findByKeycloakUserId(keycloakUserId)
        .orElseThrow(() -> new ResourceNotFoundException("User not found"));
    boolean previousEnabled = !Boolean.FALSE.equals(targetUser.getAccountEnabled());

    String bearerToken = getClientBearerToken();
    identityClient.updateUser(
        bearerToken,
        keycloakUserId,
        KeycloakUserUpdateRequest.builder()
            .enabled(!blocked)
            .build()
    );

    if (blocked) {
      try {
        identityClient.logoutUserSessions(bearerToken, keycloakUserId);
      } catch (RuntimeException ex) {
        log.warn("Could not revoke Keycloak sessions for blocked user {}: {}", keycloakUserId, ex.getMessage());
      }
    }

    Runnable persistFlag = () -> userRepository.findByKeycloakUserId(keycloakUserId).ifPresent(user -> {
      user.setAccountEnabled(!blocked);
      userRepository.save(user);
    });
    try {
      if (transactionTemplate != null) {
        transactionTemplate.executeWithoutResult(status -> persistFlag.run());
      } else {
        persistFlag.run();
      }
    } catch (RuntimeException dbFailure) {
      try {
        identityClient.updateUser(
            bearerToken,
            keycloakUserId,
            KeycloakUserUpdateRequest.builder()
                .enabled(previousEnabled)
                .build()
        );
      } catch (RuntimeException compensationFailure) {
        log.error("Failed to compensate Keycloak enabled flag for user {} after DB error",
            keycloakUserId, compensationFailure);
      }
      throw dbFailure;
    }
  }

  private String normalizeAdminRoleFilter(String role) {
    if (role == null || role.isBlank()) {
      return "ALL";
    }

    String normalizedRole = role.trim().toUpperCase(Locale.ROOT);
    if (Set.of("ALL", "HOST", "ADMIN", "USER").contains(normalizedRole)) {
      return normalizedRole;
    }

    return "ALL";
  }

  public UserProfileResponseDTO updateMe(String keycloakUserId, UserUpdateRequestDTO request) {
    User existing = getUserByKeycloakUserId(keycloakUserId);
    String previousFirstName = existing.getFirstName();
    String previousLastName = existing.getLastName();
    String nextFirstName = request.firstName() != null ? request.firstName().trim() : previousFirstName;
    String nextLastName = request.lastName() != null ? request.lastName().trim() : previousLastName;
    boolean nameChanged = request.firstName() != null || request.lastName() != null;

    if (nameChanged) {
      identityClient.updateUser(
          getClientBearerToken(),
          keycloakUserId,
          KeycloakUserUpdateRequest.builder()
              .firstName(nextFirstName)
              .lastName(nextLastName)
              .build()
      );
    }

    try {
      java.util.function.Supplier<User> saveProfile = () -> {
        User user = getUserByKeycloakUserId(keycloakUserId);
        if (request.firstName() != null) {
          user.setFirstName(request.firstName().trim());
        }
        if (request.lastName() != null) {
          user.setLastName(request.lastName().trim());
        }
        if (request.dateOfBirth() != null) {
          user.setDateOfBirth(request.dateOfBirth());
        }
        if (request.gender() != null) {
          String trimmedGender = request.gender().trim();
          user.setGender(trimmedGender.isEmpty() ? null : trimmedGender);
        }
        if (request.bio() != null) {
          String trimmedBio = request.bio().trim();
          user.setBio(trimmedBio.isEmpty() ? null : trimmedBio);
        }
        return userRepository.save(user);
      };
      User updatedUser = transactionTemplate != null
          ? transactionTemplate.execute(status -> saveProfile.get())
          : saveProfile.get();
      return toUserProfileResponse(updatedUser);
    } catch (RuntimeException dbFailure) {
      if (nameChanged) {
        try {
          identityClient.updateUser(
              getClientBearerToken(),
              keycloakUserId,
              KeycloakUserUpdateRequest.builder()
                  .firstName(previousFirstName)
                  .lastName(previousLastName)
                  .build()
          );
        } catch (RuntimeException rollbackFailure) {
          dbFailure.addSuppressed(rollbackFailure);
          log.error("Failed to compensate Keycloak name update for user {}", keycloakUserId, rollbackFailure);
        }
      }
      throw dbFailure;
    }
  }

  public UserProfileResponseDTO updateAvatar(String keycloakUserId, MultipartFile file) {
    User existing = getUserByKeycloakUserId(keycloakUserId);
    // Upload to Cloudinary outside any DB transaction so Hikari pool is not held during file upload.
    String avatarUrl = cloudinaryService.uploadAvatar(file, existing.getUserId().toString());
    java.util.function.Supplier<User> saveAvatar = () -> {
      User user = getUserByKeycloakUserId(keycloakUserId);
      user.setAvatarUrl(avatarUrl);
      return userRepository.save(user);
    };
    User updatedUser = transactionTemplate != null
        ? transactionTemplate.execute(status -> saveAvatar.get())
        : saveAvatar.get();
    return toUserProfileResponse(updatedUser);
  }

  private User getUserByKeycloakUserId(String keycloakUserId) {
    return userRepository.findByKeycloakUserId(keycloakUserId)
        .orElseThrow(() -> new ResourceNotFoundException("User not found"));
  }

  private UserProfileResponseDTO toUserProfileResponse(User user) {
    return new UserProfileResponseDTO(
        user.getUserId(),
        user.getFullName().trim(),
        user.getFirstName(),
        user.getLastName(),
        user.getDateOfBirth(),
        user.getGender(),
        user.getBio(),
        user.getAvatarUrl(),
        user.getAccountRole() == UserRole.HOST
    );
  }

  private AdminUserResponseDTO toAdminUserResponse(AdminUserRow user) {
    String fullName = ((user.getFirstName() != null ? user.getFirstName() : "")
        + " "
        + (user.getLastName() != null ? user.getLastName() : "")).trim();

    return new AdminUserResponseDTO(
        user.getUserId(),
        user.getKeycloakUserId(),
        fullName,
        user.getFirstName(),
        user.getLastName(),
        user.getAvatarUrl(),
        user.getGender(),
        Boolean.TRUE.equals(user.getHost()),
        user.getSuperhost(),
        user.getAccountEnabled(),
        getRolesFromCachedRole(user.getAccountRole()),
        user.getHostVerificationStatus(),
        user.getCreatedAt(),
        user.getUpdatedAt()
    );
  }

  private String getClientBearerToken() {
    ClientTokenExchangeResponse token = identityClient.exchangeClientToken(ClientTokenExchangeParam.builder()
        .grant_type("client_credentials")
        .client_id(clientId)
        .client_secret(clientSecret)
        .scope("openid")
        .build().toForm());
    return "Bearer " + token.getAccessToken();
  }

  public TokenExchangeResponse login(LoginRequest request) {
    var loginResponse = identityClient.exchangeToken(TokenExchangeParam.builder()
            .grant_type("password")
            .client_id(clientId)
            .client_secret(clientSecret)
            .username(request.getUsername())
            .password(request.getPassword())
            .scope("openid")
            .build().toForm());

    return loginResponse;
  }

  public UserProfileResponseDTO register(RegistrationRequest request) {
    // Exchange client Token (outside DB transaction)
    ClientTokenExchangeResponse token = identityClient.exchangeClientToken(ClientTokenExchangeParam.builder()
            .grant_type("client_credentials")
            .client_id(clientId)
            .client_secret(clientSecret)
            .scope("openid")
            .build().toForm());

    log.info("Username {}", request.getUsername());
    String bearerToken = "Bearer " + token.getAccessToken();
    String userId;
    try {
      userId = extractUserId(identityClient.createUser(
            bearerToken,
            UserCreationParam.builder()
                    .username(request.getUsername())
                    .firstName(request.getFirstName())
                    .lastName(request.getLastName())
                    .email(request.getEmail())
                    .enabled(true)
                    .emailVerified(false)
                    .credentials(List.of(Credential.builder()
                            .type("password")
                            .temporary(false)
                            .value(request.getPassword())
                            .build()))
                    .build()));
    } catch (RuntimeException creationFailure) {
      if (!mayHaveLeftIdentity(creationFailure)) {
        throw creationFailure;
      }
      OrphanIdentity orphan = findOwnOrphanIdentity(bearerToken, request)
          .orElseThrow(() -> creationFailure);
      // Not created by this call as far as we know, so a DB failure here must not delete it.
      User recovered = saveNewProfile(newProfile(request, orphan.userId(), orphan.role()));
      log.info("Completed interrupted registration for user {}", orphan.userId());
      sendWelcomeEmailBestEffort(recovered, request);
      return toUserProfileResponse(recovered);
    }
    log.info("UserId {}", userId);

    User savedProfile;
    try {
      savedProfile = saveNewProfile(newProfile(request, userId, UserRole.USER));
    } catch (RuntimeException registrationFailure) {
      Optional<User> completedElsewhere = findProfileQuietly(userId);
      if (completedElsewhere.isPresent()) {
        // A concurrent retry or /auth/me already stored this profile; deleting the identity would break it.
        return toUserProfileResponse(completedElsewhere.get());
      }
      try {
        identityClient.deleteUser(bearerToken, userId);
      } catch (RuntimeException compensationFailure) {
        registrationFailure.addSuppressed(compensationFailure);
        log.error("Failed to remove orphaned Keycloak user {}", userId, compensationFailure);
      }
      throw registrationFailure;
    }

    // Send welcome email strictly AFTER DB commit; email failure never rolls back registration.
    sendWelcomeEmailBestEffort(savedProfile, request);
    return toUserProfileResponse(savedProfile);
  }

  private record OrphanIdentity(String userId, UserRole role) {
  }

  /** 409 (an earlier attempt may have created it), timeouts/5xx and a missing Location have an unknown outcome. */
  private static boolean mayHaveLeftIdentity(RuntimeException failure) {
    if (failure instanceof FeignException feignFailure) {
      int status = feignFailure.status();
      return status == 409 || status <= 0 || status >= 500;
    }
    return failure instanceof IllegalStateException;
  }

  /**
   * Finds the Keycloak identity left behind by an interrupted registration. It is only returned when it has
   * no local profile, matches username AND email, and the caller proves ownership with the password it was
   * created with. An account that already has a profile is never touched nor password-checked here.
   */
  private Optional<OrphanIdentity> findOwnOrphanIdentity(String bearerToken, RegistrationRequest request) {
    try {
      List<KeycloakUserResponse> matches =
          identityClient.findUsersByUsername(bearerToken, request.getUsername(), true);
      KeycloakUserResponse identity = matches == null ? null : matches.stream()
          .filter(user -> request.getUsername().equalsIgnoreCase(user.getUsername()))
          .filter(user -> request.getEmail().equalsIgnoreCase(user.getEmail()))
          .filter(user -> Boolean.TRUE.equals(user.getEnabled()))
          .findFirst().orElse(null);
      if (identity == null || identity.getId() == null
          || userRepository.findByKeycloakUserId(identity.getId()).isPresent()) {
        return Optional.empty();
      }

      LoginRequest credentials = new LoginRequest();
      credentials.setUsername(request.getUsername());
      credentials.setPassword(request.getPassword());
      TokenExchangeResponse proof = login(credentials);
      if (proof == null || proof.getAccessToken() == null) {
        return Optional.empty();
      }
      // The grant also accepts e-mails as username, so check that it authenticated this very identity.
      JWTClaimsSet claims = JWTParser.parse(proof.getAccessToken()).getJWTClaimsSet();
      revokeQuietly(proof.getRefreshToken());
      if (!identity.getId().equals(claims.getSubject())) {
        return Optional.empty();
      }
      return Optional.of(new OrphanIdentity(identity.getId(), roleFromRealmAccess(claims.getClaim("realm_access"))));
    } catch (RuntimeException | ParseException ex) {
      log.warn("No interrupted registration could be recovered: {}", ex.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  private void revokeQuietly(String refreshToken) {
    try {
      logout(refreshToken);
    } catch (RuntimeException ex) {
      log.debug("Could not end the ownership-check session: {}", ex.getClass().getSimpleName());
    }
  }

  private static UserRole roleFromRealmAccess(Object realmAccess) {
    Collection<?> roles = realmAccess instanceof Map<?, ?> access
        && access.get("roles") instanceof Collection<?> values ? values : List.of();
    if (roles.contains("ADMIN")) {
      return UserRole.ADMIN;
    }
    return roles.contains("HOST") ? UserRole.HOST : UserRole.USER;
  }

  private User newProfile(RegistrationRequest request, String keycloakUserId, UserRole role) {
    User profile = userMapper.toUser(request);
    profile.setKeycloakUserId(keycloakUserId);
    profile.setAccountRole(role);
    profile.setAccountEnabled(true);
    if (request.getDateOfBirth() != null) {
      profile.setDateOfBirth(request.getDateOfBirth());
    }
    return profile;
  }

  private User saveNewProfile(User profile) {
    return transactionTemplate != null
        ? transactionTemplate.execute(status -> userRepository.saveAndFlush(profile))
        : userRepository.save(profile);
  }

  private Optional<User> findProfileQuietly(String keycloakUserId) {
    try {
      return userRepository.findByKeycloakUserId(keycloakUserId);
    } catch (RuntimeException ex) {
      return Optional.empty();
    }
  }

  /**
   * Creates the minimal profile of an authenticated user whose registration never reached the database.
   * The identity comes only from the verified token subject; names come from Keycloak.
   */
  public UserProfileResponseDTO provisionMissingProfile(Jwt jwt) {
    String keycloakUserId = jwt.getSubject();
    KeycloakUserResponse identity = identityClient.getUser(getClientBearerToken(), keycloakUserId);
    if (identity == null || !keycloakUserId.equals(identity.getId())
        || !Boolean.TRUE.equals(identity.getEnabled())
        || (identity.getUsername() != null && identity.getUsername().startsWith("service-account-"))) {
      throw new ResourceNotFoundException("User not found");
    }

    User profile = new User();
    profile.setKeycloakUserId(keycloakUserId);
    profile.setFirstName(identity.getFirstName() != null ? identity.getFirstName() : "");
    profile.setLastName(identity.getLastName() != null ? identity.getLastName() : "");
    profile.setAccountRole(roleFromRealmAccess(jwt.getClaim("realm_access")));
    profile.setAccountEnabled(true);
    try {
      User saved = saveNewProfile(profile);
      log.info("Created missing profile for user {}", keycloakUserId);
      return toUserProfileResponse(saved);
    } catch (DataIntegrityViolationException concurrentInsert) {
      return toUserProfileResponse(userRepository.findByKeycloakUserId(keycloakUserId)
          .orElseThrow(() -> concurrentInsert));
    }
  }

  private void sendWelcomeEmailBestEffort(User profile, RegistrationRequest request) {
    Runnable dispatch = () -> java.util.concurrent.CompletableFuture.runAsync(() -> {
      try {
        NotificationEvent event = NotificationEvent.builder()
                .eventId("USER_REGISTERED:" + profile.getKeycloakUserId())
                .eventType("USER_REGISTERED")
                .channel("email")
                .recipientId(profile.getKeycloakUserId())
                .recipientEmail(request.getEmail())
                .locale("en")
                .payload(Map.of(
                        "firstName", request.getFirstName(),
                        "lastName", request.getLastName(),
                        "actionUrl", frontendUrl.replaceAll("/+$", "") + "/"
                ))
                .occurredAt(Instant.now())
                .build();
        byte[] payload = objectMapper.writeValueAsBytes(event);
        kafkaTemplate.send("user.notification.email", payload);
      } catch (Exception ex) {
        log.warn("Failed to enqueue welcome email for user {}: {}", profile.getKeycloakUserId(), ex.getMessage());
      }
    });
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCommit() {
          dispatch.run();
        }
      });
    } else {
      dispatch.run();
    }
  }

  public TokenExchangeResponse refreshToken(
          String refreshToken
  ) {

    MultiValueMap<String, String> formData =
            new LinkedMultiValueMap<>();

    formData.add(
            "grant_type",
            "refresh_token"
    );

    formData.add(
            "client_id",
            clientId
    );

    formData.add(
            "client_secret",
            clientSecret
    );

    formData.add(
            "refresh_token",
            refreshToken
    );

    return identityClient.refreshToken(formData);
  }

  public void logout(String refreshToken) {
    if (refreshToken == null || refreshToken.isBlank()) {
      return;
    }

    MultiValueMap<String, String> formData = new LinkedMultiValueMap<>();
    formData.add("client_id", clientId);
    formData.add("client_secret", clientSecret);
    formData.add("refresh_token", refreshToken);
    identityClient.logout(formData);
  }

  private String extractUserId(ResponseEntity<?> response) {
    URI location = response != null ? response.getHeaders().getLocation() : null;
    if (location == null || location.getPath() == null || location.getPath().isBlank()) {
      throw new IllegalStateException("Identity provider did not return Location header for created user");
    }
    String[] parts = location.getPath().split("/");
    return parts[parts.length - 1];
  }

  public void becomeHost(String userId) {

    // Exchange client Token
    ClientTokenExchangeResponse token = identityClient.exchangeClientToken(ClientTokenExchangeParam.builder()
            .grant_type("client_credentials")
            .client_id(clientId)
            .client_secret(clientSecret)
            .scope("openid")
            .build().toForm());

    String accessToken = token.getAccessToken();

    String bearerToken =
            "Bearer " + accessToken;

    KeycloakRoleResponse roleResponse =
            identityClient.getRoleByName(
                    bearerToken,
                    "HOST"
            );

    KeycloakRoleRequest roleRequest =
            new KeycloakRoleRequest(
                    roleResponse.getId(),
                    roleResponse.getName()
            );

    identityClient.assignRealmRole(
            bearerToken,
            userId,
            List.of(roleRequest)
    );

    userRepository.findByKeycloakUserId(userId).ifPresent(user -> {
      user.setAccountRole(UserRole.HOST);
      userRepository.save(user);
    });
  }

//  // 2. Nâng cấp User lên làm Host
//  public HostProfile promoteToHost(UUID userId) {
//    User user = userRepository.findById(userId)
//        .orElseThrow(() -> new RuntimeException("User not found"));
//
//    HostProfile profile = new HostProfile();
//    profile.setUser(user);
//    profile.setJoinedAsHostAt(LocalDateTime.now());
//    profile.setIsSuperhost(false);
//    profile.setVerificationStatus("PENDING");
//
//    return hostProfileRepository.save(profile);
//  }
}
