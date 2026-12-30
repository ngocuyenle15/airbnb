package com.listingservice.service;

import com.listingservice.dto.request.BatchAvailabilityRequest;
import com.listingservice.dto.response.ApiResponse;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.repository.client.BookingAvailabilityFeignClient;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AvailabilityClientTest {

  @Test
  void failsClosedWhenBookingServiceIsUnavailable() {
    BookingAvailabilityFeignClient feignClient = mock(BookingAvailabilityFeignClient.class);
    AvailabilityClient client = new AvailabilityClient(feignClient);
    UUID listingId = UUID.randomUUID();
    LocalDate checkIn = LocalDate.now().plusDays(1);
    LocalDate checkOut = checkIn.plusDays(2);
    when(feignClient.isAvailable(listingId, checkIn, checkOut))
        .thenThrow(new IllegalStateException("booking service unavailable"));

    assertThat(client.isAvailable(listingId, checkIn, checkOut)).isFalse();
  }

  private static ApiResponse<Map<String, Boolean>> allFree(BatchAvailabilityRequest request) {
    // same rule as booking-service's BatchAvailabilityRequest: @Size(max = 100)
    if (request.listingIds().size() > 100) {
      throw new IllegalStateException("400 Bad Request");
    }
    return ApiResponse.<Map<String, Boolean>>builder()
        .data(request.listingIds().stream().collect(Collectors.toMap(UUID::toString, id -> true)))
        .build();
  }

  @Test
  void batchesOfMoreThan100IdsAreSplitAndMerged() {
    BookingAvailabilityFeignClient feignClient = mock(BookingAvailabilityFeignClient.class);
    when(feignClient.getAvailabilityBatch(any())).thenAnswer(call -> allFree(call.getArgument(0)));
    List<UUID> ids = IntStream.range(0, 250).mapToObj(i -> UUID.randomUUID()).toList();
    LocalDate checkIn = LocalDate.now().plusDays(1);

    Map<String, Boolean> result = new AvailabilityClient(feignClient).getAvailability(ids, checkIn, checkIn.plusDays(2));

    assertThat(result).hasSize(250).containsOnlyKeys(ids.stream().map(UUID::toString).toArray(String[]::new));
    verify(feignClient, times(3)).getAvailabilityBatch(any());
  }

  @Test
  void aFailedBatchIsAnErrorInsteadOfNoRoomsAvailable() {
    BookingAvailabilityFeignClient feignClient = mock(BookingAvailabilityFeignClient.class);
    when(feignClient.getAvailabilityBatch(any()))
        .thenAnswer(call -> allFree(call.getArgument(0)))
        .thenThrow(new IllegalStateException("down"));
    List<UUID> ids = IntStream.range(0, 150).mapToObj(i -> UUID.randomUUID()).toList();
    LocalDate checkIn = LocalDate.now().plusDays(1);

    assertThatThrownBy(() -> new AvailabilityClient(feignClient).getAvailability(ids, checkIn, checkIn.plusDays(2)))
        .isInstanceOf(AppException.class)
        .extracting("errorCode").isEqualTo(ErrorCode.AVAILABILITY_CHECK_FAILED);
    assertThat(ErrorCode.AVAILABILITY_CHECK_FAILED.getStatusCode().value()).isEqualTo(503);
  }
}
