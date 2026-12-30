package com.ratingservice.service.impl;

import com.ratingservice.client.BookingReviewClient;
import com.ratingservice.client.UserProfileClient;
import com.ratingservice.client.UserUploadClient;
import com.ratingservice.dto.ApiResponse;
import com.ratingservice.dto.BookingReviewContextDTO;
import com.ratingservice.dto.RatingDTO;
import com.ratingservice.dto.RatingPhotoDTO;
import com.ratingservice.entity.Rating;
import com.ratingservice.entity.RatingPhoto;
import com.ratingservice.repository.RatingRepository;
import com.ratingservice.service.RatingService;
import com.ratingservice.service.RatingServiceTokenProvider;
import com.ratingservice.service.ReviewNotificationPublisher;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** RATE-01: a review can only ever delete its own Cloudinary photos. Runs on H2 with the real repository. */
// "value" is a reserved word in H2 but not in Postgres.
@SpringBootTest(properties = "spring.datasource.url="
    + "jdbc:h2:mem:ratingphotos;DB_CLOSE_DELAY=-1;MODE=PostgreSQL;NON_KEYWORDS=VALUE")
@ActiveProfiles("test")
class RatingPhotoOwnershipTest {

  private static final String FOLDER = "airbnb/reviews/photos/";

  @Autowired private RatingService ratingService;
  @Autowired private RatingRepository ratingRepository;
  @Autowired private JdbcTemplate jdbcTemplate;
  @MockitoBean private BookingReviewClient bookingReviewClient;
  @MockitoBean private UserProfileClient userProfileClient;
  @MockitoBean private UserUploadClient userUploadClient;
  @MockitoBean private ReviewNotificationPublisher notificationPublisher;
  @MockitoBean private RatingServiceTokenProvider tokenProvider;

  @BeforeEach
  void setUp() {
    // The unique index of V20261230_01, absent from the Hibernate schema.
    jdbcTemplate.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_rating_photos_public_id ON rating_photos (public_id)");
    when(tokenProvider.bearerToken()).thenReturn("Bearer service");
    when(userProfileClient.getByKeycloakUserId(any())).thenReturn(Optional.empty());
  }

  @AfterEach
  void cleanUp() {
    SecurityContextHolder.clearContext();
    ratingRepository.deleteAll();
  }

  @Test
  void forgedPublicIdIsIgnoredSoDeletingTheReviewOnlyDeletesItsOwnPhoto() {
    create("victim", photo("victim-photo", null));
    RatingDTO attack = create("attacker", photo("attacker-photo", FOLDER + "victim-photo"));

    ratingService.deleteRating(attack.getId());

    verify(userUploadClient, timeout(3000)).deleteImage("Bearer service", FOLDER + "attacker-photo");
    verify(userUploadClient, after(300).never()).deleteImage(anyString(), eq(FOLDER + "victim-photo"));
  }

  @Test
  void photoOfAnotherReviewCannotBeAttachedOnCreateOrUpdate() {
    create("victim", photo("shared", null));
    RatingPhotoDTO sameAssetOtherUrl = new RatingPhotoDTO(null,
        "https://res.cloudinary.com/demo/image/upload/v999/" + FOLDER + "shared.png", null, 0, null);
    assertConflict(() -> create("attacker", sameAssetOtherUrl));

    RatingDTO own = create("attacker", photo("own", null));
    assertConflict(() -> ratingService.updateRating(own.getId(), payload(own.getBookingId(), sameAssetOtherUrl)));
  }

  @Test
  void forgedPublicIdStoredBeforeTheFixDoesNotDeleteTheVictimsPhoto() {
    jdbcTemplate.execute("DROP INDEX IF EXISTS uq_rating_photos_public_id");
    create("victim", photo("victim-photo", null));
    Rating old = legacyRating("attacker", "attacker-photo", FOLDER + "victim-photo");
    login("attacker");

    ratingService.deleteRating(old.getId());

    verify(userUploadClient, timeout(3000)).deleteImage("Bearer service", FOLDER + "attacker-photo");
    verify(userUploadClient, after(300).never()).deleteImage(anyString(), eq(FOLDER + "victim-photo"));
  }

  @Test
  void legacyPhotoWithoutPublicIdIsStillProtected() {
    legacyRating("victim", "legacy", null);

    assertConflict(() -> create("attacker", photo("legacy", null)));
  }

  @Test
  void editKeepsRetainedPhotosWithoutPublicIdAndCleansUpOnlyDroppedOnes() {
    RatingDTO created = create("guest", photo("keep", null), photo("drop", null));

    RatingDTO updated = ratingService.updateRating(created.getId(),
        payload(created.getBookingId(), photo("new", null), photo("keep", null)));

    assertThat(updated.getPhotos()).extracting(RatingPhotoDTO::getImageUrl)
        .containsExactly(url("new"), url("keep"));
    assertThat(jdbcTemplate.queryForList("SELECT public_id FROM rating_photos", String.class))
        .containsExactlyInAnyOrder(FOLDER + "new", FOLDER + "keep");
    verify(userUploadClient, timeout(3000)).deleteImage("Bearer service", FOLDER + "drop");
    verify(userUploadClient, after(300).never()).deleteImage(anyString(), eq(FOLDER + "keep"));
  }

  @Test
  void publicIdIsDerivedOnlyFromPlainUploadUrls() {
    assertThat(RatingServiceImpl.derivePublicId(url("a-1"))).isEqualTo(FOLDER + "a-1");
    assertThat(RatingServiceImpl.derivePublicId(
        "https://res.cloudinary.com/demo/image/upload/" + FOLDER + "a-1.webp?x=1")).isEqualTo(FOLDER + "a-1");
    assertThat(RatingServiceImpl.derivePublicId(
        "https://res.cloudinary.com/demo/image/upload/v1/other/" + FOLDER + "a.jpg")).isNull();
    assertThat(RatingServiceImpl.derivePublicId(
        "https://res.cloudinary.com/demo/image/upload/v1/" + FOLDER + "x/../a.jpg")).isNull();
    assertThatThrownBy(() -> create("guest", new RatingPhotoDTO(null,
        "https://res.cloudinary.com/demo/image/upload/v1/other/" + FOLDER + "a.jpg", null, 0, null)))
        .isInstanceOf(IllegalArgumentException.class);
    verify(userUploadClient, never()).deleteImage(anyString(), anyString());
  }

  private void assertConflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class,
        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
  }

  private RatingDTO create(String userId, RatingPhotoDTO... photos) {
    login(userId);
    String bookingId = UUID.randomUUID().toString();
    ApiResponse<BookingReviewContextDTO> context = new ApiResponse<>();
    context.setData(new BookingReviewContextDTO(bookingId, UUID.randomUUID().toString(), userId, "host",
        "COMPLETED", LocalDate.now().minusDays(3), LocalDate.now().minusDays(1), null, null, null, true));
    when(bookingReviewClient.getReviewContext(anyString(), eq(bookingId))).thenReturn(context);
    return ratingService.createRating(payload(bookingId, photos));
  }

  private Rating legacyRating(String userId, String name, String publicId) {
    Rating rating = new Rating();
    rating.setUserId(userId);
    rating.setBookingId(UUID.randomUUID().toString());
    RatingPhoto photo = new RatingPhoto();
    photo.setImageUrl(url(name));
    photo.setPublicId(publicId);
    rating.addPhoto(photo);
    return ratingRepository.saveAndFlush(rating);
  }

  private static void login(String userId) {
    Jwt jwt = Jwt.withTokenValue("token").header("alg", "none").subject(userId).build();
    SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(jwt, null));
  }

  private static RatingDTO payload(String bookingId, RatingPhotoDTO... photos) {
    RatingDTO dto = new RatingDTO();
    dto.setBookingId(bookingId);
    dto.setOverallRating(5.0);
    dto.setCleanliness(5.0);
    dto.setAccuracy(5.0);
    dto.setCheckIn(5.0);
    dto.setCommunication(5.0);
    dto.setLocation(5.0);
    dto.setValue(5.0);
    dto.setReview("A really great stay");
    dto.setPhotos(List.of(photos));
    return dto;
  }

  private static RatingPhotoDTO photo(String name, String publicId) {
    return new RatingPhotoDTO(null, url(name), publicId, 0, null);
  }

  private static String url(String name) {
    return "https://res.cloudinary.com/demo/image/upload/v1/" + FOLDER + name + ".jpg";
  }
}
