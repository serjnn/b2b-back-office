package com.corpbank.integration.dto;

import com.corpbank.common.domain.CheckStatus;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record BkiCheckResponse(
        String inn,
        CheckStatus status,
        int creditScore,
        boolean overdueDebt,
        String riskSummary
) {
}
