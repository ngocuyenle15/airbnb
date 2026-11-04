package com.paymentservice.service.iservice;

public interface IPaymentEventPublisher {
    void paymentSucceeded(String key, Object event);

    void payoutCompleted(String key, Object event);

    void refundCompleted(String key, Object event);

    void refundFailed(String key, Object event);
}
