package com.bookingservice.repository.client;

import com.bookingservice.dto.ApiResponse;
import com.bookingservice.dto.request.ListingSuspensionRequest;
import com.bookingservice.dto.request.ListingBatchRequest;
import com.bookingservice.dto.request.ListingUnsuspensionRequest;
import com.bookingservice.dto.response.ListingAccessInfoResponse;
import com.bookingservice.dto.response.ListingAvailabilityCheckResponse;
import com.bookingservice.dto.response.ListingPriceQuoteResponse;
import com.bookingservice.dto.response.ListingResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@FeignClient(name = "listing-service", path = "/listings")
public interface ListingClient {
    @GetMapping("/{listingId}")
    ApiResponse<ListingResponse> getListingById(@RequestHeader("Authorization") String token, @PathVariable UUID listingId);

    @GetMapping("/{listingId}/access-info")
    ApiResponse<ListingAccessInfoResponse> getAccessInfoByListing(
            @RequestHeader("Authorization") String token,
            @PathVariable UUID listingId
    );

    /** B5: the amount charged comes from listing-service, the same function the detail page shows. */
    @GetMapping("/{listingId}/price-quote")
    ListingPriceQuoteResponse getPriceQuote(
            @RequestHeader("Authorization") String token,
            @PathVariable("listingId") UUID listingId,
            @RequestParam("checkIn") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) java.time.LocalDate checkIn,
            @RequestParam("checkOut") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) java.time.LocalDate checkOut);

    @GetMapping("/{listingId}/availability/bookable")
    ApiResponse<ListingAvailabilityCheckResponse> checkBookableAvailability(
            @RequestHeader("Authorization") String token,
            @PathVariable("listingId") UUID listingId,
            @RequestParam("checkIn") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) java.time.LocalDate checkIn,
            @RequestParam("checkOut") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) java.time.LocalDate checkOut);

    @PostMapping("/batch")
    ApiResponse<List<ListingResponse>> getListingsByIds(
            @RequestHeader("Authorization") String token,
            @RequestBody ListingBatchRequest request
    );

    /**
     * Lấy toàn bộ listing của một host để Booking Service tự aggregate scope "All listings".
     *
     * Nếu frontend tự gọi từng listing rồi Promise.all reservations, client sẽ phải tải nhiều
     * request, dễ gặp partial failure và không thể pagination đúng ở backend. Đưa bước này vào
     * backend giúp một request reservation có cùng một transaction/query scope rõ ràng.
     */
    @GetMapping("/host/{hostId}")
    ApiResponse<List<ListingResponse>> getListingsByHost(
            @RequestHeader("Authorization") String token,
            @PathVariable("hostId") String hostId
    );

    @PatchMapping("/{listingId}/suspend")
    ApiResponse<Void> suspendListing(
            @RequestHeader("Authorization") String token,
            @PathVariable UUID listingId,
            @RequestBody ListingSuspensionRequest request
    );

    @PatchMapping("/{listingId}/unsuspend")
    ApiResponse<Void> unsuspendListing(
            @RequestHeader("Authorization") String token,
            @PathVariable UUID listingId,
            @RequestBody ListingUnsuspensionRequest request
    );
}
