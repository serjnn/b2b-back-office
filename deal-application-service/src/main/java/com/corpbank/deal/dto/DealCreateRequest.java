package com.corpbank.deal.dto;

import com.corpbank.common.domain.ProductType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

public record DealCreateRequest(
        @NotNull UUID clientId,
        @NotNull ProductType productType,
        @NotNull @Positive BigDecimal requestedAmount,
        @NotBlank @Pattern(regexp = "^[A-Z]{3}$", message = "Currency must be 3-letter ISO code") String currency,
        @Min(1) @Max(360) int termMonths,
        String managerTabNumber
) {
}
