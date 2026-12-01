package com.corpbank.mocks.dto;

import com.corpbank.common.domain.CheckStatus;

public record FnsCheckResponse(
        String inn,
        CheckStatus status,
        boolean active,
        boolean hasTaxArrears,
        boolean accountFrozen,
        String details
) {
}
