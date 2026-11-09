package com.paymentservice.service.iservice;

import com.paymentservice.dto.request.CheckoutRequest;
import com.paymentservice.dto.response.CheckoutResponse;

public interface IPaymentService {
    CheckoutResponse checkout(CheckoutRequest request, String idempotencyKey);
}
