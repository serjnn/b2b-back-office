package com.corpbank.deal.dto;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.ProductType;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record DealResponse(
        UUID dealId,
        UUID clientId,
        String innHash,
        ProductType productType,
        BigDecimal requestedAmount,
        BigDecimal approvedAmount,
        String currency,
        int termMonths,
        DealStatus status,
        int verificationCycleId,
        String rejectionReason,
        String managerTabNumber,
        String analystTabNumber,
        Instant createdAt,
        Instant updatedAt,
        Long version,
        List<DealStatusHistoryResponse> history
) {
}
