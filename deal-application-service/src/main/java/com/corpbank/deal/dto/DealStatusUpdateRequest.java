package com.corpbank.deal.dto;

import com.corpbank.common.domain.DealStatus;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record DealStatusUpdateRequest(
        @NotNull DealStatus targetStatus,
        @NotNull(message = "expectedVersion is required for optimistic locking") Long expectedVersion,
        @Positive @Digits(integer = 17, fraction = 2) BigDecimal approvedAmount,
        @Size(max = 1000) String rejectionReason,
        @Size(max = 1000) String comment
) {
    public DealStatusUpdateRequest {
        rejectionReason = rejectionReason != null && !rejectionReason.isBlank() ? rejectionReason.trim() : null;
        comment = comment != null && !comment.isBlank() ? comment.trim() : null;
    }
}
