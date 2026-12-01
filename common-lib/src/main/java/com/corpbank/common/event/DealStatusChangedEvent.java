package com.corpbank.common.event;

import com.corpbank.common.domain.DealStatus;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DealStatusChangedEvent(
        UUID eventId,
        UUID dealId,
        String innHash,
        DealStatus fromStatus,
        DealStatus toStatus,
        String changedBy,
        String comment,
        int verificationCycleId,
        Instant occurredAt
) implements CorpBankEvent {
}
