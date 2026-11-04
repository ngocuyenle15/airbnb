package com.paymentservice.service.iservice;

import com.paymentservice.dto.response.HostIncomeTransactionResponse;

import java.util.List;
import java.util.UUID;

public interface IPayoutService {
    List<HostIncomeTransactionResponse> getHostIncomeTransactions(UUID hostId);

    void processDuePayouts();
}
