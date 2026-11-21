package com.paymentservice.service;

import com.paymentservice.config.VnpayConfig;
import com.paymentservice.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

@Service
public class VnpayService {
    private static final DateTimeFormatter VNPAY_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    /** VNPAY interprets every vnp_*Date field as GMT+7 wall-clock time. */
    public static final ZoneId VNPAY_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final VnpayConfig config;
    /**
     * Source of "now". Its zone is also the zone in which this application's {@link LocalDateTime}
     * values (payment.expiresAt, providerCreatedAt, booking hold expiry) are expressed, i.e. the JVM
     * default zone in production. Every timestamp sent to VNPAY is converted from that zone to
     * {@link #VNPAY_ZONE}, so a server running in UTC no longer sends dates that are 7 hours off (P-TZ).
     */
    private final Clock clock;

    @Autowired
    public VnpayService(VnpayConfig config, Clock clock) {
        this.config = config;
        this.clock = clock;
    }

    public VnpayService(VnpayConfig config) {
        this(config, Clock.systemDefaultZone());
    }

    public String createPaymentUrl(String transactionRef, long amount, String orderInfo,
                                   String ipAddress, LocalDateTime expiresAt) {
        requireConfigured();
        if (amount < 5_000L) {
            throw BusinessException.unprocessable("VNPAY payment amount must be at least 5,000 VND");
        }
        TreeMap<String, String> params = new TreeMap<>();
        params.put("vnp_Version", config.getVersion());
        params.put("vnp_Command", "pay");
        params.put("vnp_TmnCode", config.getTmnCode());
        params.put("vnp_Amount", Math.multiplyExact(amount, 100L) + "");
        params.put("vnp_CurrCode", "VND");
        params.put("vnp_TxnRef", transactionRef);
        params.put("vnp_OrderInfo", orderInfo);
        params.put("vnp_OrderType", "other");
        params.put("vnp_Locale", "vn");
        params.put("vnp_ReturnUrl", config.getReturnUrl());
        params.put("vnp_IpAddr", normalizeIp(ipAddress));
        params.put("vnp_CreateDate", vnpayNow());
        params.put("vnp_ExpireDate", toVnpayTime(expiresAt));

        String query = canonicalQuery(params);
        return config.getPayUrl() + "?" + query + "&vnp_SecureHash=" + hmacSha512(query);
    }

    public boolean verify(Map<String, String> rawParams) {
        String supplied = rawParams.get("vnp_SecureHash");
        if (supplied == null || supplied.isBlank()) return false;
        TreeMap<String, String> signable = rawParams.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith("vnp_"))
                .filter(entry -> !entry.getKey().equals("vnp_SecureHash"))
                .filter(entry -> !entry.getKey().equals("vnp_SecureHashType"))
                .filter(entry -> entry.getValue() != null && !entry.getValue().isBlank())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (first, ignored) -> first, TreeMap::new));
        return constantTimeEquals(supplied, hmacSha512(canonicalQuery(signable)));
    }

    public String getFrontendResultUrl() {
        return config.getFrontendResultUrl();
    }

    public Map<String, Object> requestRefund(String requestId, String transactionType,
                                             String transactionRef, long amount,
                                             String providerTransactionId,
                                             LocalDateTime originalTransactionDate,
                                             String createdBy, String ipAddress, String orderInfo) {
        requireConfigured();
        return post(buildRefundBody(requestId, transactionType, transactionRef, amount,
                providerTransactionId, originalTransactionDate, createdBy, ipAddress, orderInfo));
    }

    Map<String, Object> buildRefundBody(String requestId, String transactionType,
                                        String transactionRef, long amount,
                                        String providerTransactionId,
                                        LocalDateTime originalTransactionDate,
                                        String createdBy, String ipAddress, String orderInfo) {
        String createDate = vnpayNow();
        String transactionDate = toVnpayTime(originalTransactionDate);
        String providerId = providerTransactionId == null ? "" : providerTransactionId;
        String data = String.join("|", requestId, config.getVersion(), "refund", config.getTmnCode(),
                transactionType, transactionRef, String.valueOf(Math.multiplyExact(amount, 100L)),
                providerId, transactionDate, createdBy, createDate, normalizeIp(ipAddress), orderInfo);

        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("vnp_RequestId", requestId);
        body.put("vnp_Version", config.getVersion());
        body.put("vnp_Command", "refund");
        body.put("vnp_TmnCode", config.getTmnCode());
        body.put("vnp_TransactionType", transactionType);
        body.put("vnp_TxnRef", transactionRef);
        body.put("vnp_Amount", String.valueOf(Math.multiplyExact(amount, 100L)));
        body.put("vnp_TransactionNo", providerId);
        body.put("vnp_TransactionDate", transactionDate);
        body.put("vnp_CreateBy", createdBy);
        body.put("vnp_CreateDate", createDate);
        body.put("vnp_IpAddr", normalizeIp(ipAddress));
        body.put("vnp_OrderInfo", orderInfo);
        body.put("vnp_SecureHash", hmacSha512(data));
        return body;
    }

    public Map<String, Object> queryTransaction(String requestId, String transactionRef,
                                                LocalDateTime originalTransactionDate,
                                                String ipAddress) {
        requireConfigured();
        return post(buildQueryBody(requestId, transactionRef, originalTransactionDate, ipAddress));
    }

    Map<String, Object> buildQueryBody(String requestId, String transactionRef,
                                       LocalDateTime originalTransactionDate, String ipAddress) {
        String createDate = vnpayNow();
        String transactionDate = toVnpayTime(originalTransactionDate);
        String orderInfo = "Query transaction " + transactionRef;
        String data = String.join("|", requestId, config.getVersion(), "querydr", config.getTmnCode(),
                transactionRef, transactionDate, createDate, normalizeIp(ipAddress), orderInfo);
        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("vnp_RequestId", requestId);
        body.put("vnp_Version", config.getVersion());
        body.put("vnp_Command", "querydr");
        body.put("vnp_TmnCode", config.getTmnCode());
        body.put("vnp_TxnRef", transactionRef);
        body.put("vnp_OrderInfo", orderInfo);
        body.put("vnp_TransactionDate", transactionDate);
        body.put("vnp_CreateDate", createDate);
        body.put("vnp_IpAddr", normalizeIp(ipAddress));
        body.put("vnp_SecureHash", hmacSha512(data));
        return body;
    }

    private Map<String, Object> post(Map<String, Object> body) {
        Map<?, ?> response = RestClient.create(config.getApiUrl()).post().body(body).retrieve().body(Map.class);
        if (response == null) return Map.of();
        return response.entrySet().stream().collect(Collectors.toMap(
                entry -> String.valueOf(entry.getKey()), Map.Entry::getValue));
    }

    /** Current instant formatted as VNPAY (GMT+7) wall-clock time. */
    String vnpayNow() {
        return VNPAY_TIME.format(ZonedDateTime.now(clock).withZoneSameInstant(VNPAY_ZONE));
    }

    /** Converts an application-local timestamp (expressed in the clock's zone) to VNPAY (GMT+7) time. */
    String toVnpayTime(LocalDateTime applicationLocalTime) {
        return VNPAY_TIME.format(applicationLocalTime.atZone(clock.getZone()).withZoneSameInstant(VNPAY_ZONE));
    }

    private String canonicalQuery(Map<String, String> params) {
        return params.entrySet().stream()
                .filter(entry -> entry.getValue() != null && !entry.getValue().isBlank())
                .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                .collect(Collectors.joining("&"));
    }

    private String hmacSha512(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(config.getHashSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            byte[] digest = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) hex.append(String.format("%02x", value));
            return hex.toString();
        } catch (Exception exception) {
            throw new IllegalStateException("Cannot sign VNPAY request", exception);
        }
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private String normalizeIp(String ipAddress) {
        if (ipAddress == null || ipAddress.isBlank()) return "127.0.0.1";
        String first = ipAddress.split(",")[0].trim();
        return "0:0:0:0:0:0:0:1".equals(first) ? "127.0.0.1" : first;
    }

    private boolean constantTimeEquals(String left, String right) {
        return java.security.MessageDigest.isEqual(
                left.toLowerCase().getBytes(StandardCharsets.US_ASCII),
                right.toLowerCase().getBytes(StandardCharsets.US_ASCII));
    }

    private void requireConfigured() {
        if (config.getTmnCode().isBlank() || config.getHashSecret().isBlank()) {
            throw BusinessException.unprocessable("VNPAY Sandbox is not configured");
        }
    }
}
