package com.corpbank.common.event;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.domain.CheckStatus;
import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.domain.VerificationVerdict;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CorpBankEventSerializationTest {

    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void shouldRoundTripAllDomainEventsPolymorphicallyAndDirectly() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID dealId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        String innHash = "a".repeat(64);
        Instant now = Instant.parse("2026-12-01T10:15:30Z");

        List<CorpBankEvent> events = List.of(
                new DealCreatedEvent(eventId, dealId, clientId, innHash, EntityType.LEGAL_ENTITY,
                        ProductType.CREDIT_LINE, new BigDecimal("15000000.00"), "RUB", 24, 1, "MGR001", now),
                new DealStatusChangedEvent(eventId, dealId, innHash, DealStatus.DOCS_PENDING,
                        DealStatus.VERIFICATION, "SYSTEM", "Dossier ready", 1, now),
                new DossierReadyEvent(eventId, dealId, clientId, innHash, EntityType.IE,
                        ProductType.OVERDRAFT, 2, now),
                new DossierInvalidatedEvent(eventId, dealId, innHash, "CHARTER", 3,
                        "Document revoked", now),
                new VerificationCompletedEvent(eventId, dealId, innHash, 2,
                        VerificationVerdict.MANUAL_REVIEW,
                        Map.of(CheckSource.FNS, CheckStatus.OK, CheckSource.SPARK, CheckStatus.WARNING),
                        "SPARK arbitration warning", now),
                new DealClosedEvent(eventId, dealId, clientId, innHash, ProductType.BANK_GUARANTEE,
                        new BigDecimal("12000000.00"), "RUB", 12, "MGR001", "ANL007", now)
        );

        for (CorpBankEvent event : events) {
            String json = objectMapper.writeValueAsString(event);
            CorpBankEvent polyDeserialized = objectMapper.readValue(json, CorpBankEvent.class);
            CorpBankEvent directDeserialized = objectMapper.readValue(json, event.getClass());

            assertThat(polyDeserialized).isEqualTo(event);
            assertThat(directDeserialized).isEqualTo(event);
        }
    }
}
