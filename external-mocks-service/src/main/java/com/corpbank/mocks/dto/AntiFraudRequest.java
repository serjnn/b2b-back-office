package com.corpbank.mocks.dto;

import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

public record AntiFraudRequest(
        @NotNull UUID dealId,
        @NotBlank String innHash,
        String inn,
        @NotNull EntityType entityType,
        @NotNull ProductType productType,
        @NotNull @Positive BigDecimal requestedAmount
) {
}
