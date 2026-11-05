package com.listingservice.service;

import com.listingservice.repository.client.BookingAvailabilityFeignClient;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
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
}
