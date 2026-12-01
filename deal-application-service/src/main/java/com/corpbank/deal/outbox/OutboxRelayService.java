package com.corpbank.deal.outbox;

import com.corpbank.common.event.CorpBankEvent;
import com.corpbank.deal.config.DealApplicationProperties;
import com.corpbank.deal.domain.OutboxEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Scheduled Transactional Outbox relay with broker backpressure shedding.
 *
 * <p>NEVER annotated with {@code @Transactional}: DB row claims via {@code FOR UPDATE SKIP LOCKED}
 * commit immediately before Kafka {@code .get()} calls so DB connections are never tied to broker latency.
 * When Kafka experiences consecutive failures above the threshold, remaining batch items are shed
 * cleanly back to {@code NEW} without retry penalty.
 */
@Service
public class OutboxRelayService {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelayService.class);

    private final OutboxClaimService claimService;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final DealApplicationProperties properties;
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);

    public OutboxRelayService(
            OutboxClaimService claimService,
            KafkaTemplate<String, Object> kafkaTemplate,
            ObjectMapper objectMapper,
            DealApplicationProperties properties) {
        this.claimService = claimService;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Scheduled(fixedDelay = 500)
    public void relayPendingEvents() {
        boolean degradedMode = consecutiveFailures.get() >= properties.outboxMaxConsecutiveFailures();
        int batchLimit = degradedMode ? 1 : properties.outboxBatchSize();

        List<OutboxEvent> batch = claimService.claimNextBatch(batchLimit);
        if (batch.isEmpty()) {
            return;
        }

        List<UUID> sentIds = new ArrayList<>();
        List<UUID> failedIds = new ArrayList<>();
        List<UUID> shedIds = new ArrayList<>();
        boolean shedRemaining = false;

        for (OutboxEvent outbox : batch) {
            if (shedRemaining) {
                shedIds.add(outbox.getEventId());
                continue;
            }
            try {
                CorpBankEvent event = objectMapper.readValue(outbox.getPayload(), CorpBankEvent.class);
                kafkaTemplate.send(outbox.getTopic(), outbox.getPartitionKey(), event)
                        .get(properties.outboxSendTimeoutMs(), TimeUnit.MILLISECONDS);
                sentIds.add(outbox.getEventId());
                consecutiveFailures.set(0);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                shedIds.add(outbox.getEventId());
                shedRemaining = true;
            } catch (Exception ex) {
                int failures = consecutiveFailures.incrementAndGet();
                failedIds.add(outbox.getEventId());
                log.warn("Outbox Kafka publish failed eventId={}, topic={}, consecutiveFailures={}",
                        outbox.getEventId(), outbox.getTopic(), failures, ex);
                if (failures >= properties.outboxMaxConsecutiveFailures()) {
                    log.warn("Load shedding active: releasing remaining claimed outbox batch until Kafka recovers");
                    shedRemaining = true;
                }
            }
        }

        claimService.markSent(sentIds);
        claimService.releaseFailed(failedIds, shedIds);
    }
}
