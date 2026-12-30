  package com.ratingservice.service.impl;

import com.ratingservice.client.BookingReviewClient;
import com.ratingservice.client.UserProfileClient;
import com.ratingservice.client.UserUploadClient;
import com.ratingservice.dto.BookingReviewContextDTO;
import com.ratingservice.dto.RatingDTO;
import com.ratingservice.dto.RatingPhotoDTO;
import com.ratingservice.dto.UserProfileDTO;
import com.ratingservice.entity.Rating;
import com.ratingservice.entity.RatingPhoto;
import com.ratingservice.repository.RatingRepository;
import com.ratingservice.service.RatingService;
import com.ratingservice.service.RatingServiceTokenProvider;
import com.ratingservice.service.ReviewNotificationPublisher;
import feign.FeignException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@Slf4j
@Transactional(readOnly = true)
public class RatingServiceImpl implements RatingService {

  private static final int MAX_REVIEW_PHOTOS = 5;
  private static final int MIN_REVIEW_LENGTH = 10;
  private static final int MAX_REVIEW_LENGTH = 2000;
  private static final String PHOTO_CONFLICT_MESSAGE = "A review photo is already attached to another review.";
  /** Exactly what our upload endpoint returns: optional version, no transformation, no nested folder. */
  private static final Pattern REVIEW_PHOTO_PATH = Pattern.compile(
      "/[^/]+/image/upload/(?:v\\d+/)?(airbnb/reviews/photos/[A-Za-z0-9_-]+)(?:\\.[A-Za-z0-9]+)?");

  private final RatingRepository ratingRepository;
  private final UserProfileClient userProfileClient;
  private final BookingReviewClient bookingReviewClient;
  private final UserUploadClient userUploadClient;
  private final ReviewNotificationPublisher reviewNotificationPublisher;
  private final RatingServiceTokenProvider serviceTokenProvider;
  private final String allowedCloudName;

  public RatingServiceImpl(
      RatingRepository ratingRepository,
      UserProfileClient userProfileClient,
      BookingReviewClient bookingReviewClient
  ) {
    this(ratingRepository, userProfileClient, bookingReviewClient, null, null, null, null);
  }

  public RatingServiceImpl(
      RatingRepository ratingRepository,
      UserProfileClient userProfileClient,
      BookingReviewClient bookingReviewClient,
      UserUploadClient userUploadClient,
      ReviewNotificationPublisher reviewNotificationPublisher,
      String allowedCloudName
  ) {
    this(ratingRepository, userProfileClient, bookingReviewClient, userUploadClient,
        reviewNotificationPublisher, null, allowedCloudName);
  }

  @Autowired
  public RatingServiceImpl(
      RatingRepository ratingRepository,
      UserProfileClient userProfileClient,
      BookingReviewClient bookingReviewClient,
      @Autowired(required = false) UserUploadClient userUploadClient,
      @Autowired(required = false) ReviewNotificationPublisher reviewNotificationPublisher,
      @Autowired(required = false) RatingServiceTokenProvider serviceTokenProvider,
      @Value("${cloudinary.cloud-name:}") String allowedCloudName
  ) {
    this.ratingRepository = ratingRepository;
    this.userProfileClient = userProfileClient;
    this.bookingReviewClient = bookingReviewClient;
    this.userUploadClient = userUploadClient;
    this.reviewNotificationPublisher = reviewNotificationPublisher;
    this.serviceTokenProvider = serviceTokenProvider;
    this.allowedCloudName = allowedCloudName != null && !allowedCloudName.isBlank() ? allowedCloudName.trim() : null;
  }

  @Override
  @Transactional
  public RatingDTO createRating(RatingDTO ratingDTO) {
    if (ratingDTO == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rating payload is required.");
    }

    Jwt jwt = currentJwt();
    String bookingId = requireText(ratingDTO.getBookingId(), "bookingId is required.");
    validateUuid(bookingId, "bookingId is invalid.");
    validateRatingInput(ratingDTO);

    BookingReviewContextDTO bookingContext = fetchReviewContext(jwt, bookingId);
    if (!bookingContext.canReview()) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "This booking is not eligible for review yet.");
    }

    if (ratingRepository.existsByBookingId(bookingContext.bookingId())) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "This booking has already been reviewed.");
    }

    Optional<UserProfileDTO> profile = fetchUserProfile(bookingContext.guestId());

    Rating rating = new Rating();
    rating.setListingId(bookingContext.listingId());
    rating.setUserId(bookingContext.guestId());
    rating.setHostId(bookingContext.hostId());
    rating.setBookingId(bookingContext.bookingId());
    rating.setOverallRating(ratingDTO.getOverallRating());
    rating.setCleanliness(ratingDTO.getCleanliness());
    rating.setAccuracy(ratingDTO.getAccuracy());
    rating.setCheckIn(ratingDTO.getCheckIn());
    rating.setCommunication(ratingDTO.getCommunication());
    rating.setLocation(ratingDTO.getLocation());
    rating.setValue(ratingDTO.getValue());
    rating.setReview(ratingDTO.getReview());
    rating.setReviewerFullName(profile.map(UserProfileDTO::fullName).orElse(null));
    rating.setReviewerAvatarUrl(profile.map(UserProfileDTO::avatarUrl).orElse(null));
    rating.setCreatedAt(LocalDateTime.now());
    rating.setUpdatedAt(LocalDateTime.now());
    rating.replacePhotos(toPhotoEntities(ratingDTO.getPhotos(), rating));

    try {
      // Flush immediately so a concurrent duplicate bookingId triggers DataIntegrityViolationException
      // inside this try/catch (HTTP 409) instead of escaping at commit time as HTTP 500.
      Rating savedRating = ratingRepository.saveAndFlush(rating);
      if (reviewNotificationPublisher != null) {
        reviewNotificationPublisher.publishReviewCreated(
            savedRating.getHostId(),
            savedRating.getId(),
            savedRating.getListingId(),
            savedRating.getBookingId(),
            savedRating.getOverallRating());
      }
      return convertToDTO(savedRating, profile);
    } catch (DataIntegrityViolationException exception) {
      if (isPhotoConflict(exception)) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, PHOTO_CONFLICT_MESSAGE, exception);
      }
      if (ratingRepository.existsByBookingId(bookingContext.bookingId())) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, "This booking has already been reviewed.", exception);
      }
      throw exception;
    }
  }

  @Override
  public RatingDTO getRating(String id) {
    Rating rating = ratingRepository.findById(id)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Rating not found with id: " + id));
    return convertToDTO(rating, fetchUserProfile(rating.getUserId()));
  }

  @Override
  public RatingDTO getRatingByBooking(String bookingId) {
    Jwt jwt = currentJwt();
    String normalizedBookingId = requireText(bookingId, "bookingId is required.");
    validateUuid(normalizedBookingId, "bookingId is invalid.");
    BookingReviewContextDTO bookingContext = fetchReviewContext(jwt, normalizedBookingId);

    Rating rating = ratingRepository.findByBookingId(bookingContext.bookingId())
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Review not found for this booking."));

    return convertToDTO(rating, fetchUserProfile(rating.getUserId()));
  }

  @Override
  public List<RatingDTO> getRatingsByListing(String listingId) {
    List<Rating> ratings = ratingRepository.findTop100ByListingIdOrderByCreatedAtDesc(listingId);
    Map<String, UserProfileDTO> userProfiles = userProfileClient.getByKeycloakUserIds(
        ratings.stream()
            .map(Rating::getUserId)
            .filter(userId -> userId != null && !userId.isBlank())
            .distinct()
            .toList());

    return ratings.stream()
        .map(rating -> convertToDTO(rating, Optional.ofNullable(userProfiles.get(rating.getUserId()))))
        .collect(Collectors.toList());
  }

  @Override
  public Double getAverageRating(String listingId) {
    RatingRepository.RatingSummaryProjection summary =
        ratingRepository.getListingRatingSummary(listingId);
    return summary != null && summary.getAvgRating() != null
        ? summary.getAvgRating()
        : 0.0;
  }

  @Override
  @Transactional
  public RatingDTO updateRating(String id, RatingDTO ratingDTO) {
    validateRatingInput(ratingDTO);
    Rating rating = ratingRepository.findById(id)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Rating not found with id: " + id));
    ensureCanMutateRating(rating);

    rating.setOverallRating(ratingDTO.getOverallRating());
    rating.setCleanliness(ratingDTO.getCleanliness());
    rating.setAccuracy(ratingDTO.getAccuracy());
    rating.setCheckIn(ratingDTO.getCheckIn());
    rating.setCommunication(ratingDTO.getCommunication());
    rating.setLocation(ratingDTO.getLocation());
    rating.setValue(ratingDTO.getValue());
    rating.setReview(ratingDTO.getReview());
    rating.setUpdatedAt(LocalDateTime.now());
    List<String> removedPublicIds = List.of();
    if (ratingDTO.getPhotos() != null) {
      // Photos kept by the client come back as the same entities, so only really dropped ones are cleaned up.
      List<RatingPhoto> nextPhotos = toPhotoEntities(ratingDTO.getPhotos(), rating);
      Set<String> retainedPublicIds = nextPhotos.stream()
          .map(photo -> derivePublicId(photo.getImageUrl()))
          .filter(Objects::nonNull)
          .collect(Collectors.toSet());
      removedPublicIds = ownedPublicIds(rating).stream()
          .filter(pid -> !retainedPublicIds.contains(pid))
          .toList();
      rating.replacePhotos(nextPhotos);
    }

    Rating updatedRating;
    try {
      updatedRating = ratingRepository.saveAndFlush(rating);
    } catch (DataIntegrityViolationException exception) {
      if (isPhotoConflict(exception)) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, PHOTO_CONFLICT_MESSAGE, exception);
      }
      throw exception;
    }
    scheduleCloudinaryCleanup(removedPublicIds);
    return convertToDTO(updatedRating, fetchUserProfile(updatedRating.getUserId()));
  }

  @Override
  @Transactional
  public void deleteRating(String id) {
    Rating rating = ratingRepository.findById(id)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Rating not found with id: " + id));
    ensureCanMutateRating(rating);
    List<String> publicIdsToDelete = ownedPublicIds(rating);
    ratingRepository.delete(rating);
    scheduleCloudinaryCleanup(publicIdsToDelete);
  }

  @Override
  public Page<RatingDTO> getReviewsByHost(String hostId, Pageable pageable) {
    Page<Rating> ratingsPage = ratingRepository.findByHostId(hostId, pageable);

    // Batch fetch user profiles for all reviewers
    Map<String, UserProfileDTO> userProfiles = userProfileClient.getByKeycloakUserIds(
        ratingsPage.getContent().stream()
            .map(Rating::getUserId)
            .filter(userId -> userId != null && !userId.isBlank())
            .distinct()
            .toList());

    return ratingsPage.map(rating -> convertToDTO(rating, Optional.ofNullable(userProfiles.get(rating.getUserId()))));
  }

  @Override
  public Map<String, Object> getHostRatingSummary(String hostId) {
    RatingRepository.RatingSummaryProjection summary = ratingRepository.getHostRatingSummary(hostId);
    Map<String, Object> result = new HashMap<>();

    result.put("reviewCount", summary != null && summary.getReviewCount() != null
        ? summary.getReviewCount()
        : 0L);
    result.put("overallRating", summary != null && summary.getAvgRating() != null
        ? summary.getAvgRating()
        : 0.0);

    return result;
  }

  @Override
  public Map<String, Object> getListingRatingSummary(String listingId) {
    RatingRepository.RatingSummaryProjection summary =
        ratingRepository.getListingRatingSummary(listingId);
    Map<String, Object> result = new HashMap<>();

    result.put("reviewCount", summary != null && summary.getReviewCount() != null
        ? summary.getReviewCount()
        : 0L);
    result.put("overallRating", summary != null && summary.getAvgRating() != null
        ? summary.getAvgRating()
        : 0.0);

    return result;
  }

  @Override
  public Map<String, Map<String, Object>> getListingRatingSummaries(List<String> listingIds) {
    if (listingIds == null || listingIds.isEmpty()) {
      return Map.of();
    }

    List<String> distinctListingIds = listingIds.stream()
        .filter(id -> id != null && !id.isBlank())
        .distinct()
        .toList();

    if (distinctListingIds.isEmpty()) {
      return Map.of();
    }

    Map<String, Map<String, Object>> summaries = new HashMap<>();
    for (String listingId : distinctListingIds) {
      Map<String, Object> emptySummary = new HashMap<>();
      emptySummary.put("reviewCount", 0L);
      emptySummary.put("overallRating", 0.0);
      summaries.put(listingId, emptySummary);
    }

    ratingRepository.getListingRatingSummaries(distinctListingIds).forEach(summary -> {
      Map<String, Object> result = new HashMap<>();
      result.put("reviewCount", summary.getReviewCount() != null ? summary.getReviewCount() : 0L);
      result.put("overallRating", summary.getAvgRating() != null ? summary.getAvgRating() : 0.0);
      summaries.put(summary.getListingId(), result);
    });

    return summaries;
  }

  private RatingDTO convertToDTO(Rating rating, Optional<UserProfileDTO> userProfile) {
    RatingDTO dto = new RatingDTO();
    dto.setId(rating.getId());
    dto.setListingId(rating.getListingId());
    dto.setUserId(rating.getUserId());
    dto.setHostId(rating.getHostId());
    dto.setBookingId(rating.getBookingId());
    dto.setOverallRating(rating.getOverallRating());
    dto.setCleanliness(rating.getCleanliness());
    dto.setAccuracy(rating.getAccuracy());
    dto.setCheckIn(rating.getCheckIn());
    dto.setCommunication(rating.getCommunication());
    dto.setLocation(rating.getLocation());
    dto.setValue(rating.getValue());
    dto.setReview(rating.getReview());
    dto.setCreatedAt(rating.getCreatedAt());

    String liveFullName = userProfile.map(UserProfileDTO::fullName).orElse(null);
    String liveAvatarUrl = userProfile.map(UserProfileDTO::avatarUrl).orElse(null);
    dto.setReviewerFullName(firstDefined(liveFullName, rating.getReviewerFullName()));
    dto.setReviewerAvatarUrl(firstDefined(liveAvatarUrl, rating.getReviewerAvatarUrl()));
    dto.setPhotos(toPhotoDTOs(rating.getPhotos()));
    return dto;
  }

  /**
   * Turns the requested photos into entities for {@code rating}. The public id always comes from the validated
   * URL, never from the client: it decides which Cloudinary asset gets deleted later. Photos the rating
   * already has are reused as they are; a photo of another rating is refused.
   */
  private List<RatingPhoto> toPhotoEntities(List<RatingPhotoDTO> photoDTOs, Rating rating) {
    if (photoDTOs == null || photoDTOs.isEmpty()) {
      return List.of();
    }

    if (photoDTOs.size() > MAX_REVIEW_PHOTOS) {
      throw new IllegalArgumentException("A review can include up to " + MAX_REVIEW_PHOTOS + " photos.");
    }

    LinkedHashSet<String> seenUrls = new LinkedHashSet<>();
    Set<String> seenPublicIds = new HashSet<>();
    List<RatingPhoto> photos = new ArrayList<>();

    for (int index = 0; index < photoDTOs.size(); index++) {
      RatingPhotoDTO dto = photoDTOs.get(index);
      String imageUrl = dto != null ? trimToNull(dto.getImageUrl()) : null;
      if (imageUrl == null) {
        throw new IllegalArgumentException("Review photo URL is required.");
      }
      if (imageUrl.length() > 2048) {
        throw new IllegalArgumentException("Review photo URL is too long.");
      }
      String publicId = derivePublicId(imageUrl);
      RatingPhoto current = findCurrentPhoto(rating, imageUrl, publicId);
      if (current == null
          && (publicId == null || !isTrustedReviewPhotoUrl(imageUrl, allowedCloudName))) {
        throw new IllegalArgumentException("Review photo URL must be a trusted Cloudinary image URL.");
      }
      if (!seenUrls.add(imageUrl) || (publicId != null && !seenPublicIds.add(publicId))) {
        continue;
      }
      if (current != null) {
        current.setPublicId(derivePublicId(current.getImageUrl()));
        current.setSortOrder(index);
        photos.add(current);
        continue;
      }
      if (isUsedByAnotherRating(publicId, rating.getId())) {
        throw new ResponseStatusException(HttpStatus.CONFLICT, PHOTO_CONFLICT_MESSAGE);
      }

      RatingPhoto photo = new RatingPhoto();
      photo.setImageUrl(imageUrl);
      photo.setPublicId(publicId);
      photo.setSortOrder(index);
      photo.setCreatedAt(LocalDateTime.now());
      photos.add(photo);
    }

    return photos;
  }

  private static RatingPhoto findCurrentPhoto(Rating rating, String imageUrl, String publicId) {
    return rating.getPhotos().stream()
        .filter(photo -> imageUrl.equals(photo.getImageUrl())
            || (publicId != null && publicId.equals(derivePublicId(photo.getImageUrl()))))
        .findFirst().orElse(null);
  }

  /**
   * Assets this rating may delete. Derived from the photo URLs because public ids stored before the client
   * value was ignored may be forged; assets another rating still shows are left alone.
   */
  private List<String> ownedPublicIds(Rating rating) {
    return rating.getPhotos().stream()
        .map(photo -> derivePublicId(photo.getImageUrl()))
        .filter(Objects::nonNull)
        .distinct()
        .filter(publicId -> !isUsedByAnotherRating(publicId, rating.getId()))
        .toList();
  }

  private boolean isUsedByAnotherRating(String publicId, String ratingId) {
    return ratingRepository.findPhotosByImageUrlContaining(publicId).stream()
        .filter(photo -> publicId.equals(derivePublicId(photo.getImageUrl())))
        .anyMatch(photo -> photo.getRating() == null || !Objects.equals(photo.getRating().getId(), ratingId));
  }

  private static boolean isPhotoConflict(DataIntegrityViolationException exception) {
    String message = exception.getMostSpecificCause().getMessage();
    return message != null && message.toLowerCase(Locale.ROOT).contains("uq_rating_photos_public_id");
  }

  /** Cloudinary public id of a review photo URL, or null when the URL is not one our upload endpoint returns. */
  static String derivePublicId(String imageUrl) {
    if (imageUrl == null) {
      return null;
    }
    try {
      String path = new URI(imageUrl).getRawPath();
      Matcher matcher = path == null ? null : REVIEW_PHOTO_PATH.matcher(path);
      return matcher != null && matcher.matches() ? matcher.group(1) : null;
    } catch (URISyntaxException exception) {
      return null;
    }
  }

  private List<RatingPhotoDTO> toPhotoDTOs(List<RatingPhoto> photos) {
    if (photos == null || photos.isEmpty()) {
      return List.of();
    }

    return photos.stream()
        .sorted(Comparator
            .comparing((RatingPhoto photo) -> photo.getSortOrder() != null ? photo.getSortOrder() : 0)
            .thenComparing(photo -> photo.getCreatedAt() != null ? photo.getCreatedAt() : LocalDateTime.MIN))
        .map(photo -> new RatingPhotoDTO(
            photo.getId(),
            photo.getImageUrl(),
            photo.getPublicId(),
            photo.getSortOrder(),
            photo.getCreatedAt()))
        .toList();
  }

  static boolean isTrustedReviewPhotoUrl(String value) {
    return isTrustedReviewPhotoUrl(value, null);
  }

  static boolean isTrustedReviewPhotoUrl(String value, String allowedCloudName) {
    try {
      URI uri = new URI(value);
      if (!"https".equalsIgnoreCase(uri.getScheme())
          || !"res.cloudinary.com".equalsIgnoreCase(uri.getHost())
          || uri.getPath() == null) {
        return false;
      }
      String path = uri.getPath();
      if (!path.contains("/image/upload/") || !path.contains("/airbnb/reviews/photos/")) {
        return false;
      }
      if (allowedCloudName != null && !allowedCloudName.isBlank()) {
        return path.startsWith("/" + allowedCloudName + "/image/upload/");
      }
      return true;
    } catch (URISyntaxException exception) {
      return false;
    }
  }

  private void scheduleCloudinaryCleanup(List<String> publicIds) {
    if (userUploadClient == null || publicIds == null || publicIds.isEmpty()) {
      return;
    }
    String fallbackBearer = currentBearerOrNull();
    List<String> snapshot = List.copyOf(new HashSet<>(publicIds));
    Runnable deleteTask = () -> CompletableFuture.runAsync(() -> {
      String bearer = resolveCleanupBearer(fallbackBearer);
      if (bearer == null) {
        return;
      }
      for (String publicId : snapshot) {
        try {
          userUploadClient.deleteImage(bearer, publicId);
        } catch (RuntimeException ex) {
          log.warn("Best-effort Cloudinary cleanup failed for review photo publicId={}", publicId, ex);
        }
      }
    });
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
        @Override
        public void afterCommit() {
          deleteTask.run();
        }
      });
    } else {
      deleteTask.run();
    }
  }

  private String resolveCleanupBearer(String fallbackBearer) {
    if (serviceTokenProvider != null) {
      try {
        String serviceBearer = serviceTokenProvider.bearerToken();
        if (serviceBearer != null && !serviceBearer.isBlank()) {
          return serviceBearer;
        }
      } catch (RuntimeException ex) {
        log.warn("Could not obtain service token for review photo cleanup: {}", ex.getMessage());
      }
    }
    return fallbackBearer;
  }

  private String currentBearerOrNull() {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt && jwt.getTokenValue() != null) {
      return "Bearer " + jwt.getTokenValue();
    }
    return null;
  }

  private void validateRatingInput(RatingDTO ratingDTO) {
    if (ratingDTO == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Rating payload is required.");
    }

    validateScore(ratingDTO.getOverallRating(), "overallRating");
    validateScore(ratingDTO.getCleanliness(), "cleanliness");
    validateScore(ratingDTO.getAccuracy(), "accuracy");
    validateScore(ratingDTO.getCheckIn(), "checkIn");
    validateScore(ratingDTO.getCommunication(), "communication");
    validateScore(ratingDTO.getLocation(), "location");
    validateScore(ratingDTO.getValue(), "value");

    String review = requireText(ratingDTO.getReview(), "Review content is required.");
    if (review.length() < MIN_REVIEW_LENGTH) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Review content should be at least 10 characters.");
    }
    if (review.length() > MAX_REVIEW_LENGTH) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Review content is too long.");
    }
    ratingDTO.setReview(review);
  }

  private void validateScore(Double value, String fieldName) {
    if (value == null || !Double.isFinite(value) || value < 1 || value > 5) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, fieldName + " must be between 1 and 5.");
    }
  }

  private BookingReviewContextDTO fetchReviewContext(Jwt jwt, String bookingId) {
    try {
      var response = bookingReviewClient.getReviewContext("Bearer " + jwt.getTokenValue(), bookingId);
      if (response == null || response.getData() == null) {
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Booking not found.");
      }
      return response.getData();
    } catch (FeignException.NotFound exception) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Booking not found.", exception);
    } catch (FeignException.Unauthorized exception) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication is required.", exception);
    } catch (FeignException.Forbidden exception) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot review this booking.", exception);
    } catch (FeignException.BadRequest exception) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid booking id.", exception);
    } catch (FeignException exception) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Booking service is unavailable.", exception);
    }
  }

  private void ensureCanMutateRating(Rating rating) {
    Jwt jwt = currentJwt();
    if (isAdmin(jwt)) {
      return;
    }
    if (rating.getUserId() == null || !rating.getUserId().equals(jwt.getSubject())) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot modify this review.");
    }
  }

  private boolean isAdmin(Jwt jwt) {
    Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
    Object rolesClaim = realmAccess != null ? realmAccess.get("roles") : List.of();

    if (!(rolesClaim instanceof Collection<?> roles)) {
      return false;
    }

    return roles.stream()
        .filter(String.class::isInstance)
        .map(String.class::cast)
        .map(String::toUpperCase)
        .anyMatch(role -> role.equals("ADMIN") || role.equals("ROLE_ADMIN"));
  }

  private Jwt currentJwt() {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication is required.");
    }
    return jwt;
  }

  private void validateUuid(String value, String message) {
    try {
      java.util.UUID.fromString(value);
    } catch (IllegalArgumentException exception) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message, exception);
    }
  }

  private String requireText(String value, String message) {
    String trimmed = trimToNull(value);
    if (trimmed == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
    return trimmed;
  }

  private String trimToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  private String firstDefined(String primary, String fallback) {
    if (primary != null && !primary.isBlank()) {
      return primary;
    }
    if (fallback != null && !fallback.isBlank()) {
      return fallback;
    }
    return null;
  }

  private Optional<UserProfileDTO> fetchUserProfile(String userId) {
    if (userId == null || userId.isBlank()) {
      return Optional.empty();
    }
    return userProfileClient.getByKeycloakUserId(userId);
  }
}
