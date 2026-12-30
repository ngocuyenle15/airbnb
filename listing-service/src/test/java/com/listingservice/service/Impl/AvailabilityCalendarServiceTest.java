package com.listingservice.service.Impl;

import com.listingservice.dto.request.AvailabilityRequest;
import com.listingservice.entity.AvailabilityCalendar;
import com.listingservice.entity.Listing;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.mapper.IAvailabilityCalendarMapper;
import com.listingservice.repository.AvailabilityCalendarRepository;
import com.listingservice.repository.ListingRepository;
import com.listingservice.service.AvailabilityClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AvailabilityCalendarServiceTest {

  @Mock
  private AvailabilityCalendarRepository availabilityCalendarRepository;

  @Mock
  private ListingRepository listingRepository;

  @Mock
  private IAvailabilityCalendarMapper availabilityCalendarMapper;

  @Mock
  private AvailabilityClient availabilityClient;

  @InjectMocks
  private AvailabilityCalendarService availabilityCalendarService;

  @Test
  void getAvailability_shouldReturnMissingDatesAsAvailableByDefault() {
    UUID listingId = UUID.randomUUID();
    LocalDate startDate = LocalDate.of(2026, 7, 1);
    LocalDate endDate = LocalDate.of(2026, 7, 3);

    Listing listing = Listing.builder().listingId(listingId).build();
    AvailabilityCalendar existing = AvailabilityCalendar.builder()
        .availabilityId(UUID.randomUUID())
        .listing(listing)
        .date(LocalDate.of(2026, 7, 1))
        .isAvailable(false)
        .build();

    when(listingRepository.existsById(listingId)).thenReturn(true);
    when(availabilityCalendarRepository.findByListingListingIdAndDateBetween(listingId, startDate, endDate))
        .thenReturn(List.of(existing));
    when(availabilityCalendarMapper.toResponse(existing)).thenReturn(
        com.listingservice.dto.response.AvailabilityResponse.builder()
            .availabilityId(existing.getAvailabilityId())
            .listingId(listingId)
            .date(existing.getDate())
            .isAvailable(existing.getIsAvailable())
            .build()
    );

    var response = availabilityCalendarService.getAvailability(listingId, startDate, endDate);

    assertThat(response).hasSize(3);
    assertThat(response.get(0).getDate()).isEqualTo(LocalDate.of(2026, 7, 1));
    assertThat(response.get(0).getIsAvailable()).isFalse();
    assertThat(response.get(1).getDate()).isEqualTo(LocalDate.of(2026, 7, 2));
    assertThat(response.get(1).getIsAvailable()).isTrue();
    assertThat(response.get(1).getMinNights()).isEqualTo(1);
    assertThat(response.get(2).getDate()).isEqualTo(LocalDate.of(2026, 7, 3));
    assertThat(response.get(2).getIsAvailable()).isTrue();
  }

  @Test
  void getAvailability_shouldRejectRangeExceeding366Days() {
    UUID listingId = UUID.randomUUID();
    LocalDate startDate = LocalDate.of(2026, 1, 1);
    LocalDate endDate = LocalDate.of(2027, 2, 1);

    assertThatThrownBy(() -> availabilityCalendarService.getAvailability(listingId, startDate, endDate))
        .isInstanceOf(AppException.class)
        .extracting(ex -> ((AppException) ex).getErrorCode())
        .isEqualTo(ErrorCode.INVALID_DATE_RANGE);
  }

  @Test
  void bookableCheckDoesNotExpandStaysLongerThan366Nights() {
    UUID listingId = UUID.randomUUID();
    when(listingRepository.findById(listingId)).thenReturn(java.util.Optional.of(
        Listing.builder().listingId(listingId).build()));

    var response = availabilityCalendarService.checkBookableAvailability(
        listingId, LocalDate.now().plusDays(1), LocalDate.of(9999, 12, 31));

    assertThat(response.getAvailable()).isFalse();
    assertThat(response.getReasons()).containsExactly("INVALID_DATE_RANGE");
    assertThat(response.getDailyAvailability()).isEmpty();
  }

  @Test
  void clearMaxNightsRemovesTheStoredLimit() {
    AvailabilityCalendar stored = setAvailabilityOnStoredRow(AvailabilityRequest.builder()
        .date(LocalDate.now().plusDays(10)).isAvailable(true).minNights(40).maxNights(30).clearMaxNights(true).build());

    assertThat(stored.getMaxNights()).isNull();
    assertThat(stored.getMinNights()).isEqualTo(40);
  }

  @Test
  void omittedMaxNightsKeepsTheStoredLimit() {
    AvailabilityCalendar stored = setAvailabilityOnStoredRow(AvailabilityRequest.builder()
        .date(LocalDate.now().plusDays(10)).isAvailable(true).build());

    assertThat(stored.getMaxNights()).isEqualTo(30);
  }

  /** Uses the real mapper: the bug was its "ignore nulls" strategy. */
  private AvailabilityCalendar setAvailabilityOnStoredRow(AvailabilityRequest request) {
    UUID listingId = UUID.randomUUID();
    Listing listing = Listing.builder().listingId(listingId).build();
    AvailabilityCalendar stored = AvailabilityCalendar.builder()
        .listing(listing).date(request.getDate()).minNights(1).maxNights(30).build();
    when(listingRepository.findById(listingId)).thenReturn(java.util.Optional.of(listing));
    when(availabilityCalendarRepository.findByListingListingIdAndDate(listingId, request.getDate()))
        .thenReturn(java.util.Optional.of(stored));
    when(availabilityCalendarRepository.saveAndFlush(stored)).thenReturn(stored);

    new AvailabilityCalendarService(availabilityCalendarRepository, listingRepository,
        org.mapstruct.factory.Mappers.getMapper(IAvailabilityCalendarMapper.class), availabilityClient)
        .setAvailability(listingId, request);
    return stored;
  }
}
