package com.paymentservice.service.iservice;

import com.paymentservice.dto.response.AdminPaymentOverviewResponse;
import com.paymentservice.dto.response.AdminRefundRecordResponse;
import com.paymentservice.dto.response.AdminTransactionRecordResponse;

import java.util.List;

public interface IPaymentAdminService {
    AdminPaymentOverviewResponse getOverview();

    List<AdminRefundRecordResponse> getRefunds();

    List<AdminTransactionRecordResponse> getTransactions();
}
