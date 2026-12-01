package com.corpbank.deal.dto;

import com.corpbank.common.domain.DealStatus;

import java.time.Instant;
import java.util.UUID;

public record DealStatusHistoryResponse(
        UUID historyId,
        DealStatus fromStatus,
        DealStatus toStatus,
        String changedBy,
        Instant changedAt,
        String comment
) {
}
