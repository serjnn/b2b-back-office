package com.corpbank.mocks.dto;

import com.corpbank.common.domain.CheckStatus;

public record BkiCheckResponse(
        String inn,
        CheckStatus status,
        int creditScore,
        boolean overdueDebt,
        String riskSummary
) {
}
