package com.corpbank.integration.dto;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.domain.CheckStatus;

import java.time.Instant;
import java.util.UUID;

public record VerificationAuditResponse(
        UUID auditId,
        UUID dealId,
        String innHash,
        int verificationCycleId,
        CheckSource sourceSystem,
        CheckStatus responseStatus,
        long executionTimeMs,
        String details,
        Instant createdAt
) {
}
