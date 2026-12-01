package com.corpbank.mocks.dto;

import com.corpbank.common.domain.CheckStatus;

import java.util.UUID;

public record AntiFraudResponse(
        UUID dealId,
        CheckStatus status,
        int riskScore,
        String reason
) {
}
