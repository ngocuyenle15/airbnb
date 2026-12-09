package com.paymentservice;

import com.paymentservice.config.VnpayConfig;
import com.paymentservice.service.VnpayService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;
import static org.assertj.core.api.Assertions.assertThat;

class VnpayServiceTest {
    @Test
    void generatedSandboxUrlHasValidChecksumAndMinorAmount() {
        VnpayConfig config = new VnpayConfig();
        ReflectionTestUtils.setField(config, "tmnCode", "TESTCODE");
        ReflectionTestUtils.setField(config, "hashSecret", "sandbox-secret");
        ReflectionTestUtils.setField(config, "payUrl", "https://sandbox.vnpayment.vn/paymentv2/vpcpay.html");
        ReflectionTestUtils.setField(config, "returnUrl", "https://merchant.test/vnpay/return");
        ReflectionTestUtils.setField(config, "version", "2.1.0");
        VnpayService service = new VnpayService(config);

        String url = service.createPaymentUrl("tx123", 125_000L, "Thanh toan booking 1",
                "127.0.0.1", LocalDateTime.now().plusMinutes(15));
        String query = url.substring(url.indexOf('?') + 1);
        Map<String, String> params = Arrays.stream(query.split("&"))
                .map(part -> part.split("=", 2))
                .collect(Collectors.toMap(pair -> decode(pair[0]), pair -> decode(pair[1])));

        assertThat(params.get("vnp_Amount")).isEqualTo("12500000");
        assertThat(params.get("vnp_CurrCode")).isEqualTo("VND");
        assertThat(service.verify(params)).isTrue();
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }
}
