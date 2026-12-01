package com.corpbank.deal.kafka;

import com.corpbank.common.event.KafkaTopics;
import com.corpbank.common.event.VerificationCompletedEvent;
import com.corpbank.deal.service.DealPersistenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class VerificationResultsKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(VerificationResultsKafkaConsumer.class);

    private final DealPersistenceService persistenceService;

    public VerificationResultsKafkaConsumer(DealPersistenceService persistenceService) {
        this.persistenceService = persistenceService;
    }

    @KafkaListener(topics = KafkaTopics.VERIFICATION_RESULTS, groupId = "${spring.kafka.consumer.group-id}")
    public void onVerificationCompleted(VerificationCompletedEvent event) {
        log.info("Received VerificationCompletedEvent dealId={}, cycleId={}, verdict={}",
                event.dealId(), event.verificationCycleId(), event.verdict());
        persistenceService.handleVerificationCompleted(event);
    }
}
