package com.corpbank.deal.kafka;

import com.corpbank.common.event.DossierInvalidatedEvent;
import com.corpbank.common.event.DossierReadyEvent;
import com.corpbank.common.event.KafkaTopics;
import com.corpbank.deal.service.DealPersistenceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@KafkaListener(topics = KafkaTopics.DOCUMENTS_EVENTS, groupId = "${spring.kafka.consumer.group-id}")
public class DocumentEventsKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(DocumentEventsKafkaConsumer.class);

    private final DealPersistenceService persistenceService;

    public DocumentEventsKafkaConsumer(DealPersistenceService persistenceService) {
        this.persistenceService = persistenceService;
    }

    @KafkaHandler
    public void onDossierReady(DossierReadyEvent event) {
        log.info("Received DossierReadyEvent dealId={}, cycleId={}",
                event.dealId(), event.verificationCycleId());
        persistenceService.handleDossierReady(event);
    }

    @KafkaHandler
    public void onDossierInvalidated(DossierInvalidatedEvent event) {
        log.info("Received DossierInvalidatedEvent dealId={}, revokedDocType={}, newCycleId={}",
                event.dealId(), event.revokedDocType(), event.newVerificationCycleId());
        persistenceService.handleDossierInvalidated(event);
    }

    @KafkaHandler(isDefault = true)
    public void onUnknown(Object payload) {
        log.debug("Ignoring unrelated event on {}: {}",
                KafkaTopics.DOCUMENTS_EVENTS, payload != null ? payload.getClass().getSimpleName() : "null");
    }
}
