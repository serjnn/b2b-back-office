package com.corpbank.integration.dto;

import com.corpbank.common.domain.ProductType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DealLookupResponse(
        UUID dealId,
        UUID clientId,
        ProductType productType,
        BigDecimal requestedAmount,
        String managerTabNumber
) {
}
