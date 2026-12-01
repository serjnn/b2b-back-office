package com.corpbank.reporting.dto;

import java.time.Instant;
import java.util.Map;

public record FunnelReportResponse(
        long totalDeals,
        Map<String, Long> countsByStatus,
        double avgDocsStageHours,
        double avgUnderwritingHours,
        double avgTotalCycleDays,
        long slaBreachedCount,
        Instant generatedAt
) {
    public FunnelReportResponse {
        countsByStatus = countsByStatus != null ? Map.copyOf(countsByStatus) : Map.of();
    }
}
