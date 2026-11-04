package com.paymentservice.service.iservice;

import com.paymentservice.dto.request.CheckoutRequest;
import com.paymentservice.dto.response.CheckoutResponse;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;

import java.util.UUID;

public interface IPaymentService {
    CheckoutResponse checkout(CheckoutRequest request, String idempotencyKey) throws StripeException;

    void handleWebhookEvent(
            String eventType,
            PaymentIntent paymentIntent,
            UUID bookingId,
            String stripeEventId,
            String rawPayload
    );
}
