package com.corpbank.integration.kafka;

import com.corpbank.common.event.DossierReadyEvent;
import com.corpbank.common.event.KafkaTopics;
import com.corpbank.integration.service.VerificationOrchestratorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

@Component
@KafkaListener(topics = KafkaTopics.DOCUMENTS_EVENTS, groupId = "${spring.kafka.consumer.group-id}")
public class DossierEventsKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(DossierEventsKafkaConsumer.class);

    private final VerificationOrchestratorService orchestratorService;

    public DossierEventsKafkaConsumer(VerificationOrchestratorService orchestratorService) {
        this.orchestratorService = orchestratorService;
    }

    @KafkaHandler
    public void onDossierReady(DossierReadyEvent event, Acknowledgment ack) {
        log.info("Received DossierReadyEvent eventId={}, dealId={}, cycleId={}",
                event.eventId(), event.dealId(), event.verificationCycleId());
        orchestratorService.processDossierReady(event);
        ack.acknowledge();
    }

    @KafkaHandler(isDefault = true)
    public void onOtherDocumentEvent(Object payload, Acknowledgment ack) {
        log.debug("Ignoring unrelated event on {}: {}",
                KafkaTopics.DOCUMENTS_EVENTS, payload != null ? payload.getClass().getSimpleName() : "null");
        ack.acknowledge();
    }
}
