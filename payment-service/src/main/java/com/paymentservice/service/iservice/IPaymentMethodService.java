package com.paymentservice.service.iservice;

import com.paymentservice.dto.request.CreatePaymentMethodRequest;
import com.paymentservice.dto.response.PaymentMethodResponse;

import java.util.List;
import java.util.UUID;

public interface IPaymentMethodService {
    PaymentMethodResponse createPaymentMethod(UUID userId, CreatePaymentMethodRequest request);

    List<PaymentMethodResponse> getUserPaymentMethods(UUID userId);

    PaymentMethodResponse getPaymentMethod(UUID paymentMethodId);

    void deletePaymentMethod(UUID paymentMethodId);

    PaymentMethodResponse setAsDefault(UUID userId, UUID paymentMethodId);
}
