package com.corpbank.common.event;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import java.time.Instant;
import java.util.UUID;

/**
 * Polymorphic contract for all domain events published across Kafka topics.
 * Using a sealed interface with explicit {@code eventType} discriminator makes both Outbox JSONB payloads
 * and multi-event Kafka topics (e.g. {@code corp.documents.events}) self-describing.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "eventType")
@JsonSubTypes({
        @JsonSubTypes.Type(value = DealCreatedEvent.class, name = "DEAL_CREATED"),
        @JsonSubTypes.Type(value = DealStatusChangedEvent.class, name = "DEAL_STATUS_CHANGED"),
        @JsonSubTypes.Type(value = DossierReadyEvent.class, name = "DOSSIER_READY"),
        @JsonSubTypes.Type(value = DossierInvalidatedEvent.class, name = "DOSSIER_INVALIDATED"),
        @JsonSubTypes.Type(value = VerificationCompletedEvent.class, name = "VERIFICATION_COMPLETED"),
        @JsonSubTypes.Type(value = DealClosedEvent.class, name = "DEAL_CLOSED")
})
public sealed interface CorpBankEvent permits
        DealCreatedEvent,
        DealStatusChangedEvent,
        DossierReadyEvent,
        DossierInvalidatedEvent,
        VerificationCompletedEvent,
        DealClosedEvent {

    UUID eventId();

    UUID dealId();

    String innHash();

    Instant occurredAt();
}
