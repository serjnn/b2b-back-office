package com.corpbank.client.dto;

import java.time.Instant;
import java.util.UUID;

public record HoldingResponse(
        UUID holdingId,
        String holdingName,
        UUID headCompanyId,
        Instant createdAt
) {
}
