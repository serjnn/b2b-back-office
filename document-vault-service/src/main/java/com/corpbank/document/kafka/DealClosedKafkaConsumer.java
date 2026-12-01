package com.corpbank.document.kafka;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.event.DealClosedEvent;
import com.corpbank.common.event.KafkaTopics;
import com.corpbank.document.service.DocumentVaultService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class DealClosedKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(DealClosedKafkaConsumer.class);

    private final DocumentVaultService vaultService;

    public DealClosedKafkaConsumer(DocumentVaultService vaultService) {
        this.vaultService = vaultService;
    }

    @KafkaListener(topics = KafkaTopics.DEALS_CLOSED, groupId = "${spring.kafka.consumer.group-id}-closed")
    public void onDealClosed(DealClosedEvent event) {
        if (event == null || event.dealId() == null) {
            return;
        }
        log.info("Locking dossier mutations after DealClosedEvent dealId={}", event.dealId());
        vaultService.syncDealStatus(event.dealId(), DealStatus.CLOSED_WON);
    }
}
