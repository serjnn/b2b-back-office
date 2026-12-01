package com.corpbank.integration.dto;

import com.corpbank.common.domain.CheckStatus;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record AntiFraudResponse(
        UUID dealId,
        CheckStatus status,
        int riskScore,
        String reason
) {
}
