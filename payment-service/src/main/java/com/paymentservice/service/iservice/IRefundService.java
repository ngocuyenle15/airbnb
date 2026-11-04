package com.paymentservice.service.iservice;

import com.paymentservice.dto.request.BookingRefundRequest;
import com.paymentservice.dto.response.RefundResponse;

import java.util.List;
import java.util.UUID;

public interface IRefundService {
    RefundResponse processBookingRefund(UUID bookingId, BookingRefundRequest request);

    void updateRefundStatus(UUID refundId, String newStatus);

    RefundResponse getRefund(UUID refundId);

    List<RefundResponse> getTransactionRefunds(UUID transactionId);
}
