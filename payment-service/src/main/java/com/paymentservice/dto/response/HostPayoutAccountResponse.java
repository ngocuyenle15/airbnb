package com.paymentservice.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;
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
    @JsonProperty("isDefault")
    private boolean isDefault;
    private String status;
}
