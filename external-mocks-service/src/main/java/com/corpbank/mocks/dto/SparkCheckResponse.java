package com.corpbank.mocks.dto;

import com.corpbank.common.domain.CheckStatus;

public record SparkCheckResponse(
        String inn,
        CheckStatus status,
        int activeArbitrationsCount,
        String riskSummary
) {
}
