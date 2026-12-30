package com.listingservice.service;

import com.listingservice.dto.request.BatchAvailabilityRequest;
import com.listingservice.dto.response.ApiResponse;
import com.listingservice.dto.response.BookingAvailabilityCalendarResponse;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.repository.client.BookingAvailabilityFeignClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@Slf4j
@RequiredArgsConstructor
public class AvailabilityClient {

  /** booking-service rejects a batch with more ids than this (BatchAvailabilityRequest @Size). */
  static final int MAX_BATCH_SIZE = 100;

  private final BookingAvailabilityFeignClient bookingAvailabilityFeignClient;

  public boolean isAvailable(UUID listingId, LocalDate checkIn, LocalDate checkOut) {
    if (listingId == null || checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)) {
      return false;
    }

    try {
      ApiResponse<Boolean> response = bookingAvailabilityFeignClient.isAvailable(listingId, checkIn, checkOut);
      return response != null && Boolean.TRUE.equals(response.getData());
    } catch (Exception ex) {
      log.warn("Failed to check booking availability for listingId={}. Treating it as unavailable.", listingId, ex);
      return false;
    }
  }

  public BookingAvailabilityResult checkBookingAvailability(UUID listingId, LocalDate checkIn, LocalDate checkOut) {
    if (listingId == null || checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)) {
      return new BookingAvailabilityResult(false, true);
    }

    try {
      ApiResponse<Boolean> response = bookingAvailabilityFeignClient.isAvailable(listingId, checkIn, checkOut);
      if (response == null || response.getData() == null) {
        return new BookingAvailabilityResult(false, false);
      }

      return new BookingAvailabilityResult(Boolean.TRUE.equals(response.getData()), true);
    } catch (Exception ex) {
      log.warn("Failed to strictly check booking availability for listingId={}.", listingId, ex);
      return new BookingAvailabilityResult(false, false);
    }
  }

  public BookingUnavailableDatesResult getUnavailableDates(UUID listingId, LocalDate checkIn, LocalDate checkOut) {
    if (listingId == null || checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)) {
      return new BookingUnavailableDatesResult(List.of(), true);
    }

    try {
      ApiResponse<BookingAvailabilityCalendarResponse> response =
          bookingAvailabilityFeignClient.getUnavailableDates(listingId, checkIn, checkOut);
      BookingAvailabilityCalendarResponse data = response != null ? response.getData() : null;
      List<LocalDate> unavailableDates = data != null && data.getUnavailableDates() != null
          ? data.getUnavailableDates()
          : List.of();

      return new BookingUnavailableDatesResult(unavailableDates, true);
    } catch (Exception ex) {
      log.warn("Failed to get booking unavailable dates for listingId={}.", listingId, ex);
      return new BookingUnavailableDatesResult(List.of(), false);
    }
  }

  /**
   * Availability per listing id, asked in batches of {@link #MAX_BATCH_SIZE}. A failed batch is an
   * error (503), never "no rooms available": the caller cannot tell the two apart otherwise.
   */
  public Map<String, Boolean> getAvailability(List<UUID> listingIds, LocalDate checkIn, LocalDate checkOut) {
    if (listingIds == null || listingIds.isEmpty()) {
      return Map.of();
    }

    Map<String, Boolean> merged = new HashMap<>();
    for (int from = 0; from < listingIds.size(); from += MAX_BATCH_SIZE) {
      List<UUID> batch = List.copyOf(listingIds.subList(from, Math.min(from + MAX_BATCH_SIZE, listingIds.size())));
      merged.putAll(getAvailabilityBatch(batch, checkIn, checkOut));
    }
    return merged;
  }

  private Map<String, Boolean> getAvailabilityBatch(List<UUID> listingIds, LocalDate checkIn, LocalDate checkOut) {
    ApiResponse<Map<String, Boolean>> response;
    try {
      response = bookingAvailabilityFeignClient.getAvailabilityBatch(
          new BatchAvailabilityRequest(listingIds, checkIn, checkOut));
    } catch (Exception ex) {
      log.warn("Failed to batch check booking availability of {} listings.", listingIds.size(), ex);
      throw new AppException(ErrorCode.AVAILABILITY_CHECK_FAILED);
    }
    if (response == null || response.getData() == null) {
      log.warn("booking-service returned no availability data for {} listings.", listingIds.size());
      throw new AppException(ErrorCode.AVAILABILITY_CHECK_FAILED);
    }
    return response.getData();
  }

  public boolean hasActiveBookings(UUID listingId) {
    if (listingId == null) {
      return false;
    }

    try {
      ApiResponse<Boolean> response = bookingAvailabilityFeignClient.hasActiveBookings(listingId);
      return response != null && Boolean.TRUE.equals(response.getData());
    } catch (Exception ex) {
      log.warn("Failed to check active bookings for listingId={}. Blocking deactivation for safety.", listingId, ex);
      return true;
    }
  }

  public record BookingAvailabilityResult(boolean available, boolean serviceAvailable) {
  }

  public record BookingUnavailableDatesResult(List<LocalDate> unavailableDates, boolean serviceAvailable) {
  }
}
