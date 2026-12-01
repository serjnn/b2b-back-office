package com.corpbank.deal.dto;

import com.corpbank.common.domain.DealStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

public record DealStatusUpdateRequest(
        @NotNull DealStatus targetStatus,
        Long expectedVersion,
        @Positive BigDecimal approvedAmount,
        String rejectionReason,
        String comment
) {
}
