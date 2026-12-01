package com.corpbank.reporting.dto;

import java.time.Instant;

public record ExportAuditEntry(
        String actor,
        String role,
        long rowsExported,
        String statusFilter,
        String productTypeFilter,
        Instant exportedAt
) {
}
