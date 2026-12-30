package com.paymentservice.service;

import com.paymentservice.config.VnpayConfig;
import com.paymentservice.exception.BusinessException;
import com.paymentservice.exception.VnpayRequestNotSentException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketTimeoutException;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

@Service
public class VnpayService {
    private static final DateTimeFormatter VNPAY_TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    /** VNPAY interprets every vnp_*Date field as GMT+7 wall-clock time. */
    public static final ZoneId VNPAY_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Duration HTTP_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration HTTP_READ_TIMEOUT = Duration.ofSeconds(15);

    private final VnpayConfig config;
    /**
     * Source of "now". Its zone is also the zone in which this application's {@link LocalDateTime}
     * values (payment.expiresAt, providerCreatedAt, booking hold expiry) are expressed, i.e. the JVM
     * default zone in production. Every timestamp sent to VNPAY is converted from that zone to
     * {@link #VNPAY_ZONE}, so a server running in UTC no longer sends dates that are 7 hours off (P-TZ).
     */
    private final Clock clock;
    private final RestClient restClient;

    @Autowired
    public VnpayService(VnpayConfig config, Clock clock) {
        this.config = config;
        this.clock = clock;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(HTTP_CONNECT_TIMEOUT);
        factory.setReadTimeout(HTTP_READ_TIMEOUT);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public VnpayService(VnpayConfig config) {
        this(config, Clock.systemDefaultZone());
    }

    public String createPaymentUrl(String transactionRef, long amount, String orderInfo,
                                   String ipAddress, LocalDateTime expiresAt) {
        return createPaymentUrl(transactionRef, amount, orderInfo, ipAddress, expiresAt, LocalDateTime.now(clock));
    }

    public String createPaymentUrl(String transactionRef, long amount, String orderInfo,
                                   String ipAddress, LocalDateTime expiresAt, LocalDateTime createdAt) {
        requireConfigured();
        if (amount < 5_000L) {
            throw BusinessException.unprocessable("VNPAY payment amount must be at least 5,000 VND");
        }
        LocalDateTime effectiveCreatedAt = createdAt != null ? createdAt : LocalDateTime.now(clock);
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
        params.put("vnp_CreateDate", toVnpayTime(effectiveCreatedAt));
        params.put("vnp_ExpireDate", toVnpayTime(expiresAt));

        String query = canonicalQuery(params);
        return config.getPayUrl() + "?" + query + "&vnp_SecureHash=" + hmacSha512(query);
    }

    public boolean verify(Map<String, String> rawParams) {
        if (rawParams == null) return false;
        String supplied = rawParams.get("vnp_SecureHash");
        if (supplied == null || supplied.isBlank()) return false;
        String expectedTmnCode = config.getTmnCode();
        String suppliedTmnCode = rawParams.get("vnp_TmnCode");
        if (expectedTmnCode != null && !expectedTmnCode.isBlank()
                && !expectedTmnCode.equals(suppliedTmnCode)) {
            return false;
        }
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

    /**
     * Asks VNPAY to refund. A returned map is always correctly signed, including rejections.
     *
     * @throws VnpayRequestNotSentException when the request certainly never reached VNPAY; every other
     *         exception means the outcome is unknown and the refund must not be sent again blindly
     */
    public Map<String, Object> requestRefund(String requestId, String transactionType,
                                             String transactionRef, long amount,
                                             String providerTransactionId,
                                             LocalDateTime originalTransactionDate,
                                             String createdBy, String ipAddress, String orderInfo) {
        Map<String, Object> body;
        try {
            requireConfigured();
            body = buildRefundBody(requestId, transactionType, transactionRef, amount,
                    providerTransactionId, originalTransactionDate, createdBy, ipAddress, orderInfo);
        } catch (RuntimeException exception) {
            throw new VnpayRequestNotSentException("VNPAY refund was not sent: " + exception.getMessage(), exception);
        }
        Map<String, Object> response;
        try {
            response = post(body);
        } catch (ResourceAccessException exception) {
            if (isConnectFailure(exception)) {
                throw new VnpayRequestNotSentException("VNPAY is unreachable, refund was not sent", exception);
            }
            throw exception;
        }
        verifyApiResponseIntegrity(response, "refund", transactionRef);
        return response;
    }

    /** True only when no connection was established. HttpURLConnection reports both timeouts with one type. */
    static boolean isConnectFailure(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof UnknownHostException
                    || cause instanceof NoRouteToHostException) {
                return true;
            }
            if (cause instanceof SocketTimeoutException && cause.getMessage() != null
                    && cause.getMessage().toLowerCase(java.util.Locale.ROOT).startsWith("connect timed out")) {
                return true;
            }
        }
        return false;
    }

    /**
     * PAY-06: the guest was (or may have been) charged although VNPAY does not call the payment
     * successful: 04 reversed after the bank debit, 05/06 refund in progress, 07 suspected fraud.
     */
    public static boolean isUnverifiedCharge(String responseCode, String transactionStatus) {
        return "07".equals(responseCode)
                || (transactionStatus != null
                    && java.util.Set.of("04", "05", "06", "07").contains(transactionStatus));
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
        Map<String, Object> response = post(buildQueryBody(requestId, transactionRef, originalTransactionDate, ipAddress));
        verifyApiResponseIntegrity(response, "querydr", transactionRef);
        return response;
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
        Map<?, ?> response = restClient.post().uri(config.getApiUrl()).body(body).retrieve().body(Map.class);
        return toNullSafeMap(response);
    }

    static Map<String, Object> toNullSafeMap(Map<?, ?> response) {
        if (response == null || response.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> result = new LinkedHashMap<>(response.size());
        for (Map.Entry<?, ?> entry : response.entrySet()) {
            if (entry.getKey() != null) {
                result.put(String.valueOf(entry.getKey()), entry.getValue());
            }
        }
        return result;
    }

    void verifyApiResponseIntegrity(Map<String, Object> response, String command, String expectedTxnRef) {
        if (response == null || response.isEmpty()) {
            throw BusinessException.downstream("VNPAY " + command + " returned an empty response");
        }
        String responseCode = response.get("vnp_ResponseCode") == null
                ? "" : String.valueOf(response.get("vnp_ResponseCode")).trim();
        boolean isSuccess = "00".equals(responseCode);

        Object tmnCode = response.get("vnp_TmnCode");
        if (config.getTmnCode() != null && !config.getTmnCode().isBlank()) {
            if (tmnCode == null || String.valueOf(tmnCode).isBlank()) {
                if (isSuccess) {
                    throw BusinessException.downstream("VNPAY " + command + " response missing TmnCode");
                }
            } else if (!config.getTmnCode().equals(String.valueOf(tmnCode))) {
                throw BusinessException.downstream("VNPAY " + command + " response TmnCode mismatch");
            }
        }
        Object txnRef = response.get("vnp_TxnRef");
        if (expectedTxnRef != null && !expectedTxnRef.isBlank()) {
            if (txnRef == null || String.valueOf(txnRef).isBlank()) {
                if (isSuccess) {
                    throw BusinessException.downstream("VNPAY " + command + " response missing TxnRef");
                }
            } else if (!expectedTxnRef.equals(String.valueOf(txnRef))) {
                throw BusinessException.downstream("VNPAY " + command + " response TxnRef mismatch");
            }
        }
        Object suppliedHash = response.get("vnp_SecureHash");
        if (suppliedHash == null || String.valueOf(suppliedHash).isBlank()) {
            // An unsigned refund rejection cannot be trusted either: it would trigger a second refund.
            if (isSuccess || "refund".equals(command)) {
                throw BusinessException.downstream("VNPAY " + command + " response missing signature");
            }
            return;
        }
        String data = buildResponseSignData(response, command);
        if (!constantTimeEquals(String.valueOf(suppliedHash), hmacSha512(data))) {
            throw BusinessException.downstream("VNPAY " + command + " response signature verification failed");
        }
    }

    private String buildResponseSignData(Map<String, Object> r, String command) {
        if ("refund".equals(command)) {
            return String.join("|",
                    str(r.get("vnp_ResponseId")),
                    str(r.get("vnp_Command")),
                    str(r.get("vnp_ResponseCode")),
                    str(r.get("vnp_Message")),
                    str(r.get("vnp_TmnCode")),
                    str(r.get("vnp_TxnRef")),
                    str(r.get("vnp_Amount")),
                    str(r.get("vnp_BankCode")),
                    str(r.get("vnp_PayDate")),
                    str(r.get("vnp_TransactionNo")),
                    str(r.get("vnp_TransactionType")),
                    str(r.get("vnp_TransactionStatus")),
                    str(r.get("vnp_OrderInfo")));
        }
        return String.join("|",
                str(r.get("vnp_ResponseId")),
                str(r.get("vnp_Command")),
                str(r.get("vnp_ResponseCode")),
                str(r.get("vnp_Message")),
                str(r.get("vnp_TmnCode")),
                str(r.get("vnp_TxnRef")),
                str(r.get("vnp_Amount")),
                str(r.get("vnp_BankCode")),
                str(r.get("vnp_PayDate")),
                str(r.get("vnp_TransactionNo")),
                str(r.get("vnp_TransactionType")),
                str(r.get("vnp_TransactionStatus")),
                str(r.get("vnp_OrderInfo")),
                str(r.get("vnp_PromotionCode")),
                str(r.get("vnp_PromotionAmount")));
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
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
