package com.corpbank.document.kafka;

import com.corpbank.common.event.DealCreatedEvent;
import com.corpbank.common.event.DealStatusChangedEvent;
import com.corpbank.common.event.KafkaTopics;
import com.corpbank.document.service.DocumentVaultService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@KafkaListener(topics = KafkaTopics.DEALS_EVENTS, groupId = "${spring.kafka.consumer.group-id}")
public class DealCreatedKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(DealCreatedKafkaConsumer.class);

    private final DocumentVaultService vaultService;

    public DealCreatedKafkaConsumer(DocumentVaultService vaultService) {
        this.vaultService = vaultService;
    }

    @KafkaHandler
    public void onDealCreated(DealCreatedEvent event) {
        log.info("Initializing dossier for DealCreatedEvent dealId={}, entityType={}, productType={}",
                event.dealId(), event.entityType(), event.productType());
        vaultService.initializeDossierIdempotently(event);
    }

    @KafkaHandler
    public void onDealStatusChanged(DealStatusChangedEvent event) {
        log.info("Syncing dossier dealStatus for dealId={}, toStatus={}", event.dealId(), event.toStatus());
        vaultService.syncDealStatus(event.dealId(), event.toStatus());
    }

    @KafkaHandler(isDefault = true)
    public void onOtherDealEvent(Object payload) {
        log.debug("Ignoring non-creation event on {}: {}",
                KafkaTopics.DEALS_EVENTS, payload != null ? payload.getClass().getSimpleName() : "null");
    }
}
