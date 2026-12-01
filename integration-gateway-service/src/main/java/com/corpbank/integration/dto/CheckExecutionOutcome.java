package com.corpbank.integration.dto;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.domain.CheckStatus;

public record CheckExecutionOutcome(
        CheckSource source,
        CheckStatus status,
        long executionTimeMs,
        String details,
        boolean cacheHit
) {
}
