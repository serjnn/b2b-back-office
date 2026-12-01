package com.corpbank.common.event;

import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DossierReadyEvent(
        UUID eventId,
        UUID dealId,
        UUID clientId,
        String innHash,
        EntityType entityType,
        ProductType productType,
        int verificationCycleId,
        Instant occurredAt
) implements CorpBankEvent {
}
