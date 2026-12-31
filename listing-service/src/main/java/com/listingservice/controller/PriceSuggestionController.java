package com.listingservice.controller;

import com.listingservice.dto.request.ListingPriceSuggestionRequest;
import com.listingservice.dto.request.PriceSuggestionDraftRequest;
import com.listingservice.dto.response.ApiResponse;
import com.listingservice.dto.response.PriceSuggestionResponse;
import com.listingservice.security.CanManageListing;
import com.listingservice.service.IPriceSuggestionService;
import jakarta.validation.Valid;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/listings")
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class PriceSuggestionController {

    IPriceSuggestionService priceSuggestionService;

    /**
     * Step 6 (listing creation): listing is not persisted yet, so client submits draft attributes.
     */
    @PreAuthorize("hasAuthority('ROLE_HOST')")
    @PostMapping("/pricing/suggest")
    public ResponseEntity<ApiResponse<PriceSuggestionResponse>> suggestForDraft(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody PriceSuggestionDraftRequest request) {
        String hostId = jwt != null ? jwt.getSubject() : null;
        log.info("REST request for smart price suggestion (draft) by host {}", hostId);
        PriceSuggestionResponse response = priceSuggestionService.suggestForDraft(request, hostId);
        return ResponseEntity.ok(
                ApiResponse.<PriceSuggestionResponse>builder()
                        .code(1000)
                        .message("Price suggestion generated successfully")
                        .data(response)
                        .build());
    }

    /**
     * Listing editor (pricing section): loads persisted listing + ratings + superhost,
     * with optional request overrides for unsaved edits.
     */
    @CanManageListing
    @PostMapping("/{listingId}/pricing/suggest")
    public ResponseEntity<ApiResponse<PriceSuggestionResponse>> suggestForListing(
            @PathVariable UUID listingId,
            @Valid @RequestBody(required = false) ListingPriceSuggestionRequest request) {
        log.info("REST request for smart price suggestion for listing ID: {}", listingId);
        PriceSuggestionResponse response = priceSuggestionService.suggestForListing(listingId, request);
        return ResponseEntity.ok(
                ApiResponse.<PriceSuggestionResponse>builder()
                        .code(1000)
                        .message("Price suggestion generated successfully")
                        .data(response)
                        .build());
    }
}
