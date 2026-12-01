package com.corpbank.integration.dto;

import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;

import java.math.BigDecimal;
import java.util.UUID;

public record AntiFraudRequest(
        UUID dealId,
        String innHash,
        String inn,
        EntityType entityType,
        ProductType productType,
        BigDecimal requestedAmount
) {
}
