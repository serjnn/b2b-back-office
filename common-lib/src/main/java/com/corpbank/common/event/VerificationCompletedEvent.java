package com.corpbank.common.event;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.domain.CheckStatus;
import com.corpbank.common.domain.VerificationVerdict;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record VerificationCompletedEvent(
        UUID eventId,
        UUID dealId,
        String innHash,
        int verificationCycleId,
        VerificationVerdict verdict,
        Map<CheckSource, CheckStatus> checkResults,
        String summary,
        Instant occurredAt
) implements CorpBankEvent {

    public VerificationCompletedEvent {
        checkResults = checkResults != null ? Map.copyOf(checkResults) : Map.of();
    }
}
