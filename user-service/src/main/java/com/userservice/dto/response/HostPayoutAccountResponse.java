package com.userservice.dto.response;

import com.userservice.entity.HostPayoutAccountStatus;
import java.util.UUID;

public record HostPayoutAccountResponse(
        UUID id,
        UUID hostId,
        String bankCode,
        String bankName,
        String accountNumberMasked,
        String accountNumber,
        String accountHolderName,
        boolean isDefault,
        HostPayoutAccountStatus status
) {}
