package com.paymentservice.repository.client;

import com.paymentservice.dto.request.CreateBookingRequest;
import com.paymentservice.dto.request.UpdateBookingStatusRequest;
import com.paymentservice.dto.response.BookingResponse;
import com.paymentservice.dto.response.CreateBookingResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@FeignClient(name = "booking-service", path = "/bookings")
public interface BookingClient {
    @PostMapping
    CreateBookingResponse createBooking(@RequestHeader("Authorization") String token,
                                        @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                        @RequestBody CreateBookingRequest request);

    @PostMapping(value = "/{id}/status")
    BookingResponse updateBookingStatus (@RequestHeader("Authorization") String token,
                                         @PathVariable UUID id,
                                         @RequestBody UpdateBookingStatusRequest request);

    @GetMapping(value = "/{id}")
    BookingResponse getBooking(@RequestHeader("Authorization") String token,
                               @PathVariable UUID id);
}
