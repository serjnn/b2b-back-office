package com.corpbank.integration.dto;

import com.corpbank.common.domain.CheckStatus;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SparkCheckResponse(
        String inn,
        CheckStatus status,
        int activeArbitrationsCount,
        String riskSummary
) {
}
