package com.corpbank.common.event;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record DossierInvalidatedEvent(
        UUID eventId,
        UUID dealId,
        String innHash,
        String revokedDocType,
        int newVerificationCycleId,
        String reason,
        Instant occurredAt
) implements CorpBankEvent {
}
