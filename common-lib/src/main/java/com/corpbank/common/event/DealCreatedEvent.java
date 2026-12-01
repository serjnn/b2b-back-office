package com.corpbank.common.event;

import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DealCreatedEvent(
        UUID eventId,
        UUID dealId,
        UUID clientId,
        String innHash,
        EntityType entityType,
        ProductType productType,
        BigDecimal requestedAmount,
        String currency,
        int termMonths,
        int verificationCycleId,
        String managerTabNumber,
        Instant occurredAt
) implements CorpBankEvent {
}
