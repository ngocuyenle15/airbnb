package com.listingservice.controller;

import com.listingservice.dto.response.AmenityResponse;
import com.listingservice.security.CanManageListing;
import com.listingservice.security.ListingAuthorizationService;
import com.listingservice.dto.response.ApiResponse;
import com.listingservice.service.IListingAmenityService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/listings/{listingId}/amenities")
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class ListingAmenityController {

    IListingAmenityService listingAmenityService;
    ListingAuthorizationService listingAuthorizationService;

    @CanManageListing
    @PostMapping("/{amenityId}")
    public ResponseEntity<ApiResponse<Void>> addAmenityToListing(
            @PathVariable UUID listingId,
            @PathVariable UUID amenityId) {
        log.info("REST request to add amenity ID: {} to listing ID: {}", amenityId, listingId);
        listingAmenityService.addAmenityToListing(listingId, amenityId);
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .code(1000)
                        .message("Amenity added to listing successfully")
                        .build());
    }

    @CanManageListing
    @DeleteMapping("/{amenityId}")
    public ResponseEntity<ApiResponse<Void>> removeAmenityFromListing(
            @PathVariable UUID listingId,
            @PathVariable UUID amenityId) {
        log.info("REST request to remove amenity ID: {} from listing ID: {}", amenityId, listingId);
        listingAmenityService.removeAmenityFromListing(listingId, amenityId);
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .code(1000)
                        .message("Amenity removed from listing successfully")
                        .build());
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<AmenityResponse>>> getListingAmenities(
            @PathVariable UUID listingId,
            Authentication authentication) {
        log.info("REST request to get amenities for listing ID: {}", listingId);
        listingAuthorizationService.assertCanReadListing(listingId, authentication);
        List<AmenityResponse> response = listingAmenityService.getListingAmenities(listingId);
        return ResponseEntity.ok(
                ApiResponse.<List<AmenityResponse>>builder()
                        .code(1000)
                        .message("Listing amenities retrieved successfully")
                        .data(response)
                        .build());
    }

    @CanManageListing
    @PutMapping
    public ResponseEntity<ApiResponse<Void>> updateListingAmenities(
            @PathVariable UUID listingId,
            @RequestBody List<UUID> amenityIds) {
        log.info("REST request to update amenities for listing ID: {}", listingId);
        listingAmenityService.updateListingAmenities(listingId, amenityIds);
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .code(1000)
                        .message("Listing amenities updated successfully")
                        .build());
    }

    @CanManageListing
    @PutMapping("/names")
    public ResponseEntity<ApiResponse<Void>> updateListingAmenityNames(
            @PathVariable UUID listingId,
            @RequestBody List<String> amenityNames) {
        log.info("REST request to update amenity names for listing ID: {}", listingId);
        listingAmenityService.updateListingAmenityNames(listingId, amenityNames);
        return ResponseEntity.ok(
                ApiResponse.<Void>builder()
                        .code(1000)
                        .message("Listing amenities updated successfully")
                        .build());
    }
}
