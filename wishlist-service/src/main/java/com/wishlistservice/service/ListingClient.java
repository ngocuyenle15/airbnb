package com.wishlistservice.service;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.UUID;

@FeignClient(name = "listing-service", path = "/listings")
public interface ListingClient {

  @GetMapping("/{listingId}")
  ListingEnvelope getListing(@PathVariable UUID listingId);

  record ListingEnvelope(ListingSummary data) {}

  record ListingSummary(UUID listingId, String status) {}
}
