package com.listingservice.service.Impl;

import com.listingservice.dto.response.CompositeListingResponse;
import com.listingservice.dto.response.PublicHostResponseDTO;
import com.listingservice.constant.ListingStatus;
import com.listingservice.entity.HouseRules;
import com.listingservice.exception.AppException;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPricing;
import com.listingservice.entity.CustomPricing;
import com.listingservice.repository.CustomPricingRepository;
import com.listingservice.repository.ListingRepository;
import java.util.List;
import com.listingservice.service.AvailabilityClient;
import com.listingservice.service.HostProfileClient;
import com.listingservice.service.RatingClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ListingDetailServiceTest {

  @Mock
  private ListingRepository listingRepository;

  @Mock
  private HostProfileClient hostProfileClient;

  @Mock
  private AvailabilityClient availabilityClient;

  @Mock
  private RatingClient ratingClient;

  @Mock
  private CustomPricingRepository customPricingRepository;

  @InjectMocks
  private ListingDetailService listingDetailService;

  @Test
  void getDetail_shouldIncludeAverageRating() {
    UUID listingId = UUID.randomUUID();
    LocalDate checkIn = LocalDate.now().plusDays(20);
    LocalDate checkOut = checkIn.plusDays(2);

    ListingPricing pricing = ListingPricing.builder()
        .basePrice(new BigDecimal("100"))
        .cleaningFee(new BigDecimal("20"))
        .serviceFeePercentage(new BigDecimal("10"))
        .build();

    Listing listing = Listing.builder()
        .listingId(listingId)
        .hostId("kc-host-1")
        .title("Room with view")
        .description("Quiet and central")
        .status(ListingStatus.ACTIVE)
        .maxGuests(4)
        .address("1 Main Street")
        .city("Da Lat")
        .country("Vietnam")
        .pricing(pricing)
        .build();

    when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
    when(availabilityClient.isAvailable(listingId, checkIn, checkOut)).thenReturn(true);
    when(hostProfileClient.getHostProfile(listing.getHostId()))
        .thenReturn(hostProfile("kc-host-1", "Nguyen Van A", "https://img.example/avatar.png"));
    when(ratingClient.getAverageRating(listingId)).thenReturn(new BigDecimal("4.75"));

    CompositeListingResponse response = listingDetailService.getDetail(
        listingId,
        checkIn,
        checkOut,
        2,
        0,
        0,
        0);

    assertNotNull(response.getRating());
    assertEquals(new BigDecimal("4.75"), response.getRating().getAverage());
    assertNotNull(response.getHost());
    assertEquals("Nguyen Van A", response.getHost().getFullName());
    assertEquals("https://img.example/avatar.png", response.getHost().getAvatarUrl());
    assertEquals("Da Lat, Vietnam", response.getLocation());
  }

  @Test
  void getDetailRejectsCapacityAndPetRuleViolations() {
    UUID listingId = UUID.randomUUID();
    LocalDate checkIn = LocalDate.now().plusDays(10);
    Listing listing = Listing.builder()
        .listingId(listingId)
        .hostId("host-1")
        .status(ListingStatus.ACTIVE)
        .maxGuests(2)
        .houseRules(HouseRules.builder().petsAllowed(false).childrenAllowed(true).build())
        .build();
    when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));

    assertThatThrownBy(() -> listingDetailService.getDetail(
        listingId, checkIn, checkIn.plusDays(2), 3, 0, 0, 0))
        .isInstanceOf(AppException.class);
    assertThatThrownBy(() -> listingDetailService.getDetail(
        listingId, checkIn, checkIn.plusDays(2), 2, 0, 0, 1))
        .isInstanceOf(AppException.class);
  }

  @Test
  void getDetailQuoteUsesCustomWeekendAndWeeklyPricingNotBasePriceTimesNights() {
    UUID listingId = UUID.randomUUID();
    // next Monday at least 10 days ahead
    LocalDate checkIn = LocalDate.now().plusDays(10);
    while (checkIn.getDayOfWeek() != java.time.DayOfWeek.MONDAY) {
      checkIn = checkIn.plusDays(1);
    }
    LocalDate checkOut = checkIn.plusDays(7);
    ListingPricing pricing = ListingPricing.builder()
        .basePrice(new BigDecimal("100"))
        .weekendPrice(new BigDecimal("200"))
        .weeklyDiscount(new BigDecimal("10"))
        .cleaningFee(new BigDecimal("20"))
        .serviceFeePercentage(new BigDecimal("10"))
        .build();
    Listing listing = Listing.builder()
        .listingId(listingId)
        .hostId("host-1")
        .status(ListingStatus.ACTIVE)
        .maxGuests(2)
        .pricing(pricing)
        .build();
    when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
    when(customPricingRepository.findByListingListingIdAndDateBetween(listingId, checkIn, checkOut.minusDays(1)))
        .thenReturn(List.of(CustomPricing.builder().date(checkIn.plusDays(1)).price(new BigDecimal("300")).build()));

    CompositeListingResponse response = listingDetailService.getDetail(listingId, checkIn, checkOut, 1, 0, 0, 0);

    // Mon 100, Tue custom 300, Wed 100, Thu 100, Fri 200, Sat 200, Sun 100 = 1100
    // weekly 10% -> 110 discount, nights 990, service 99, cleaning 20 -> 1109
    CompositeListingResponse.PriceQuoteData quote = response.getPricing();
    assertThat(quote.getBasePrice()).isEqualByComparingTo("1100");
    assertThat(quote.getDiscount()).isEqualByComparingTo("110");
    assertThat(quote.getDiscountType()).isEqualTo("WEEKLY");
    assertThat(quote.getServiceFee()).isEqualByComparingTo("99");
    assertThat(quote.getCleaningFee()).isEqualByComparingTo("20");
    assertThat(quote.getTotalPrice()).isEqualByComparingTo("1109");
    assertThat(quote.getNightlyPrices()).hasSize(7);
    assertEquals(new BigDecimal("100"), response.getPricePerNight());
  }

  @Test
  void priceQuoteEndpointChargesExactlyWhatTheDetailPageShowsWithoutRemoteCalls() {
    UUID listingId = UUID.randomUUID();
    LocalDate checkIn = LocalDate.now().plusDays(10);
    while (checkIn.getDayOfWeek() != java.time.DayOfWeek.MONDAY) {
      checkIn = checkIn.plusDays(1);
    }
    LocalDate checkOut = checkIn.plusDays(7);
    ListingPricing pricing = ListingPricing.builder()
        .basePrice(new BigDecimal("100")).weekendPrice(new BigDecimal("200"))
        .weeklyDiscount(new BigDecimal("10")).cleaningFee(new BigDecimal("20"))
        .serviceFeePercentage(new BigDecimal("10")).build();
    Listing listing = Listing.builder().listingId(listingId).hostId("host-1")
        .status(ListingStatus.ACTIVE).maxGuests(2).pricing(pricing).build();
    when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
    when(customPricingRepository.findByListingListingIdAndDateBetween(listingId, checkIn, checkOut.minusDays(1)))
        .thenReturn(List.of(CustomPricing.builder().date(checkIn.plusDays(1)).price(new BigDecimal("300")).build()));

    CompositeListingResponse.PriceQuoteData quote = listingDetailService.getPriceQuote(listingId, checkIn, checkOut);

    assertThat(quote.getTotalPrice()).isEqualByComparingTo("1109");
    assertThat(quote.getDiscount()).isEqualByComparingTo("110");
    org.mockito.Mockito.verifyNoInteractions(availabilityClient, hostProfileClient, ratingClient);

    final LocalDate in = checkIn;
    listing.setStatus(ListingStatus.INACTIVE);
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> listingDetailService.getPriceQuote(listingId, in, checkOut))
        .isInstanceOf(com.listingservice.exception.AppException.class);
    LocalDate sameDay = checkIn;
    listing.setStatus(ListingStatus.ACTIVE);
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> listingDetailService.getPriceQuote(listingId, sameDay, sameDay))
        .isInstanceOf(com.listingservice.exception.AppException.class);
  }

  private CompositeListingResponse.HostProfileData hostProfile(String keycloakUserId, String fullName, String avatarUrl) {
    CompositeListingResponse.HostProfileData host = new CompositeListingResponse.HostProfileData();
    host.setUserId(null);
    host.setFullName(fullName);
    host.setAvatarUrl(avatarUrl);
    host.setSuperHost(Boolean.TRUE);
    host.setJoinedAt(Instant.parse("2025-01-01T00:00:00Z"));
    return host;
  }

  @Test
  void quoteAndDetailRejectStaysLongerThan366Nights() {
    UUID listingId = UUID.randomUUID();
    LocalDate checkIn = LocalDate.now().plusDays(20);
    LocalDate checkOut = LocalDate.of(9999, 12, 31);
    when(listingRepository.findById(listingId)).thenReturn(Optional.of(
        Listing.builder().listingId(listingId).status(ListingStatus.ACTIVE).maxGuests(4).build()));

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> listingDetailService.getPriceQuote(listingId, checkIn, checkOut))
        .extracting("errorCode").isEqualTo(com.listingservice.exception.ErrorCode.INVALID_DATE_RANGE);
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> listingDetailService.getDetail(listingId, checkIn, checkOut, 1, 0, 0, 0))
        .extracting("errorCode").isEqualTo(com.listingservice.exception.ErrorCode.INVALID_DATE_RANGE);
    org.mockito.Mockito.verifyNoInteractions(customPricingRepository);
  }
}
