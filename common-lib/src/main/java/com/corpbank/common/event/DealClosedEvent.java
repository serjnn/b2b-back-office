package com.corpbank.common.event;

import com.corpbank.common.domain.ProductType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DealClosedEvent(
        UUID eventId,
        UUID dealId,
        UUID clientId,
        String innHash,
        ProductType productType,
        BigDecimal approvedAmount,
        String currency,
        int termMonths,
        String managerTabNumber,
        String analystTabNumber,
        Instant occurredAt
) implements CorpBankEvent {
}
