package com.corpbank.deal.dto;

import com.corpbank.common.domain.ProductType;
import com.corpbank.common.validation.ValidCurrency;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

public record DealCreateRequest(
        @NotNull UUID clientId,
        @NotNull ProductType productType,
        @NotNull @Positive @Digits(integer = 17, fraction = 2) BigDecimal requestedAmount,
        @NotBlank @ValidCurrency String currency,
        @Min(1) @Max(360) int termMonths,
        @Size(max = 64) String managerTabNumber
) {
    public DealCreateRequest {
        currency = currency != null ? currency.trim().toUpperCase() : null;
        managerTabNumber = managerTabNumber != null && !managerTabNumber.isBlank()
                ? managerTabNumber.trim()
                : null;
    }
}
