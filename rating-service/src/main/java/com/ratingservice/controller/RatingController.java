package com.ratingservice.controller;

import com.ratingservice.dto.BatchListingRatingSummaryRequest;
import com.ratingservice.dto.RatingDTO;
import com.ratingservice.service.RatingService;
import lombok.RequiredArgsConstructor;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/ratings")
@RequiredArgsConstructor
public class RatingController {

  private static final Set<String> ALLOWED_HOST_REVIEW_SORTS = Set.of(
      "createdAt", "overallRating", "updatedAt");

  private final RatingService ratingService;

  @PostMapping
  public ResponseEntity<RatingDTO> createRating(@RequestBody RatingDTO ratingDTO) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(ratingService.createRating(ratingDTO));
  }

  @GetMapping("/{id}")
  public ResponseEntity<RatingDTO> getRating(@PathVariable String id) {
    return ResponseEntity.ok(ratingService.getRating(id));
  }

  @GetMapping("/bookings/{bookingId}")
  public ResponseEntity<RatingDTO> getRatingByBooking(@PathVariable String bookingId) {
    return ResponseEntity.ok(ratingService.getRatingByBooking(bookingId));
  }

  @GetMapping("/listing/{listingId}")
  public ResponseEntity<List<RatingDTO>> getRatingsByListing(@PathVariable String listingId) {
    return ResponseEntity.ok(ratingService.getRatingsByListing(listingId));
  }

  @GetMapping("/listing/{listingId}/average")
  public ResponseEntity<Double> getAverageRating(@PathVariable String listingId) {
    return ResponseEntity.ok(ratingService.getAverageRating(listingId));
  }

  @GetMapping("/listing/{listingId}/summary")
  public ResponseEntity<Map<String, Object>> getListingRatingSummary(@PathVariable String listingId) {
    return ResponseEntity.ok(ratingService.getListingRatingSummary(listingId));
  }

  @PostMapping("/listings/summary")
  public ResponseEntity<Map<String, Map<String, Object>>> getListingRatingSummaries(
      @Valid @RequestBody BatchListingRatingSummaryRequest request) {
    return ResponseEntity.ok(ratingService.getListingRatingSummaries(request.listingIds()));
  }

  @PutMapping("/{id}")
  public ResponseEntity<RatingDTO> updateRating(
      @PathVariable String id,
      @RequestBody RatingDTO ratingDTO) {
    return ResponseEntity.ok(ratingService.updateRating(id, ratingDTO));
  }

  @DeleteMapping("/{id}")
  public ResponseEntity<Void> deleteRating(@PathVariable String id) {
    ratingService.deleteRating(id);
    return ResponseEntity.noContent().build();
  }

  /**
   * Get paginated reviews for a host
   */
  @GetMapping("/host/{hostId}")
  public ResponseEntity<Page<RatingDTO>> getReviewsByHost(
      @PathVariable String hostId,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "10") int size,
      @RequestParam(defaultValue = "createdAt") String sort,
      @RequestParam(defaultValue = "DESC") String direction) {

    Sort.Direction sortDirection;
    try {
      sortDirection = Sort.Direction.fromString(direction);
    } catch (IllegalArgumentException exception) {
      sortDirection = Sort.Direction.DESC;
    }
    String safeSort = ALLOWED_HOST_REVIEW_SORTS.contains(sort) ? sort : "createdAt";
    Pageable pageable = PageRequest.of(
        Math.max(page, 0),
        Math.min(Math.max(size, 1), 100),
        Sort.by(sortDirection, safeSort));

    return ResponseEntity.ok(ratingService.getReviewsByHost(hostId, pageable));
  }

  /**
   * Get rating summary for a host
   */
  @GetMapping("/summary/host/{hostId}")
  public ResponseEntity<Map<String, Object>> getHostRatingSummary(@PathVariable String hostId) {
    return ResponseEntity.ok(ratingService.getHostRatingSummary(hostId));
  }
}

