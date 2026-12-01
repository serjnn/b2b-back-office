package com.corpbank.deal.outbox;

import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.event.DealCreatedEvent;
import com.corpbank.common.event.KafkaTopics;
import com.corpbank.deal.config.DealApplicationProperties;
import com.corpbank.deal.domain.OutboxEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxRelayServiceUnitTest {

    @Mock
    private OutboxClaimService claimService;

    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void shouldShedRemainingBatchWhenConsecutiveKafkaFailuresReachThreshold() throws Exception {
        DealApplicationProperties props = new DealApplicationProperties("http://localhost:8081", "pepper", 50, 1000L, 1);
        OutboxRelayService relayService = new OutboxRelayService(claimService, kafkaTemplate, objectMapper, props);

        OutboxEvent event1 = createOutboxEvent();
        OutboxEvent event2 = createOutboxEvent();
        when(claimService.claimNextBatch(50)).thenReturn(List.of(event1, event2));

        CompletableFuture failedFuture = new CompletableFuture<>();
        failedFuture.completeExceptionally(new RuntimeException("Kafka broker down"));
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenReturn(failedFuture);

        relayService.relayPendingEvents();

        // Only first event attempted; second event was shed cleanly without retry penalty.
        verify(kafkaTemplate, times(1)).send(anyString(), anyString(), any());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UUID>> failedCaptor = ArgumentCaptor.forClass(List.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<UUID>> shedCaptor = ArgumentCaptor.forClass(List.class);
        verify(claimService).releaseFailed(failedCaptor.capture(), shedCaptor.capture());

        assertThat(failedCaptor.getValue()).containsExactly(event1.getEventId());
        assertThat(shedCaptor.getValue()).containsExactly(event2.getEventId());

        // Next tick in degraded mode must claim only a single probe event.
        when(claimService.claimNextBatch(1)).thenReturn(List.of());
        relayService.relayPendingEvents();
        verify(claimService).claimNextBatch(1);
    }

    private OutboxEvent createOutboxEvent() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID dealId = UUID.randomUUID();
        DealCreatedEvent payload = new DealCreatedEvent(
                eventId, dealId, UUID.randomUUID(), "a".repeat(64),
                EntityType.LEGAL_ENTITY, ProductType.CREDIT_LINE,
                new BigDecimal("1000000.00"), "RUB", 12, 1, "MGR001", Instant.now()
        );
        return new OutboxEvent(eventId, dealId, payload.innHash(), KafkaTopics.DEALS_EVENTS,
                objectMapper.writeValueAsString(payload));
    }
}
