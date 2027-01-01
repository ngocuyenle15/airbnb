package com.listingservice.service;

import com.listingservice.dto.request.ListingPriceSuggestionRequest;
import com.listingservice.dto.request.PriceSuggestionDraftRequest;
import com.listingservice.dto.response.PriceSuggestionResponse;

import java.util.UUID;

public interface IPriceSuggestionService {

    PriceSuggestionResponse suggestForDraft(PriceSuggestionDraftRequest request, String hostId);

    PriceSuggestionResponse suggestForListing(UUID listingId, ListingPriceSuggestionRequest overrides);
}
