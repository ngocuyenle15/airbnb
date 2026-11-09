package com.paymentservice.config;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

@Getter
@Configuration
public class VnpayConfig {
    @Value("${vnpay.tmn-code:}")
    private String tmnCode;

    @Value("${vnpay.hash-secret:}")
    private String hashSecret;

    @Value("${vnpay.pay-url:https://sandbox.vnpayment.vn/paymentv2/vpcpay.html}")
    private String payUrl;

    @Value("${vnpay.api-url:https://sandbox.vnpayment.vn/merchant_webapi/api/transaction}")
    private String apiUrl;

    @Value("${vnpay.return-url:http://localhost:8888/api/v1/payments/vnpay/return}")
    private String returnUrl;

    @Value("${vnpay.frontend-result-url:http://localhost:3000/payment/result}")
    private String frontendResultUrl;

    @Value("${vnpay.version:2.1.0}")
    private String version;
}
