package com.paymentservice.dto.response;

import lombok.Data;
import java.util.UUID;

@Data
public class HostPayoutAccountResponse {
    private UUID id;
    private UUID hostId;
    private String bankCode;
    private String bankName;
    private String accountNumberMasked;
    private String accountNumber;
    private String accountHolderName;
    private boolean isDefault;
    private String status;
}
