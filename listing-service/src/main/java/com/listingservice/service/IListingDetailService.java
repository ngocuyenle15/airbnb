package com.listingservice.service;

import com.listingservice.dto.response.CompositeListingResponse;

import java.time.LocalDate;
import java.util.UUID;

public interface IListingDetailService {
  CompositeListingResponse getDetail(
      UUID listingId,
      LocalDate checkIn,
      LocalDate checkOut,
      Integer adults,
      Integer children,
      Integer infants,
      Integer pets);

  /** Price of a stay only (no availability/host/rating calls). Used by booking-service to charge. */
  CompositeListingResponse.PriceQuoteData getPriceQuote(UUID listingId, LocalDate checkIn, LocalDate checkOut);
}
