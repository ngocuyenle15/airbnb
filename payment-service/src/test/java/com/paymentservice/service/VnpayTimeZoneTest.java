package com.paymentservice.service;

import com.paymentservice.config.VnpayConfig;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** P-TZ: every timestamp sent to VNPAY must be GMT+7, whatever the JVM zone is. */
class VnpayTimeZoneTest {

    // 2026-01-01T00:00:00Z == 2026-01-01T07:00:00 in Asia/Ho_Chi_Minh
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private static VnpayService service(ZoneId serverZone) {
        VnpayConfig config = new VnpayConfig();
        ReflectionTestUtils.setField(config, "tmnCode", "TESTCODE");
        ReflectionTestUtils.setField(config, "hashSecret", "sandbox-secret");
        ReflectionTestUtils.setField(config, "payUrl", "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html");
        ReflectionTestUtils.setField(config, "returnUrl", "https://merchant.test/vnpay/return");
        ReflectionTestUtils.setField(config, "version", "2.1.0");
        return new VnpayService(config, Clock.fixed(NOW, serverZone));
    }

    private static Map<String, String> params(String url) {
        return Arrays.stream(url.substring(url.indexOf('?') + 1).split("&"))
                .map(part -> part.split("=", 2))
                .collect(Collectors.toMap(p -> URLDecoder.decode(p[0], StandardCharsets.UTF_8),
                        p -> URLDecoder.decode(p[1], StandardCharsets.UTF_8)));
    }

    @Test
    void paymentUrlOnUtcServerSendsCreateAndExpireDateInVietnamTime() {
        VnpayService service = service(ZoneOffset.UTC);
        // Application-local (UTC) expiry 12 minutes from now.
        LocalDateTime expiresAt = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC).plusMinutes(12);

        Map<String, String> params = params(service.createPaymentUrl("tx1", 100_000L, "info", "127.0.0.1", expiresAt));

        assertThat(params.get("vnp_CreateDate")).isEqualTo("20260101070000");
        assertThat(params.get("vnp_ExpireDate")).isEqualTo("20260101071200");
        assertThat(params.get("vnp_ExpireDate")).isGreaterThan(params.get("vnp_CreateDate"));
        assertThat(service.verify(params)).isTrue();
    }

    @Test
    void paymentUrlOnVietnamServerIsUnchanged() {
        VnpayService service = service(VnpayService.VNPAY_ZONE);
        LocalDateTime expiresAt = LocalDateTime.of(2026, 1, 1, 7, 12, 0);

        Map<String, String> params = params(service.createPaymentUrl("tx1", 100_000L, "info", "127.0.0.1", expiresAt));

        assertThat(params.get("vnp_CreateDate")).isEqualTo("20260101070000");
        assertThat(params.get("vnp_ExpireDate")).isEqualTo("20260101071200");
    }

    @Test
    void refundBodyConvertsOriginalTransactionDateToVietnamTime() {
        VnpayService service = service(ZoneOffset.UTC);
        LocalDateTime paidAtUtc = LocalDateTime.of(2025, 12, 31, 23, 30, 0);

        Map<String, Object> body = service.buildRefundBody("req", "02", "tx1", 100_000L, "999",
                paidAtUtc, "payment-service", "127.0.0.1", "refund");

        assertThat(body.get("vnp_TransactionDate")).isEqualTo("20260101063000");
        assertThat(body.get("vnp_CreateDate")).isEqualTo("20260101070000");
    }

    @Test
    void queryBodyConvertsOriginalTransactionDateToVietnamTime() {
        VnpayService service = service(ZoneOffset.UTC);
        LocalDateTime paidAtUtc = LocalDateTime.of(2025, 12, 31, 23, 30, 0);

        Map<String, Object> body = service.buildQueryBody("req", "tx1", paidAtUtc, "127.0.0.1");

        assertThat(body.get("vnp_TransactionDate")).isEqualTo("20260101063000");
        assertThat(body.get("vnp_CreateDate")).isEqualTo("20260101070000");
    }
}
