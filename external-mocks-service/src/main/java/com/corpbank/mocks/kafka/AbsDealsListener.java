package com.corpbank.mocks.kafka;

import com.corpbank.common.event.DealClosedEvent;
import com.corpbank.common.event.KafkaTopics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
public class AbsDealsListener {

    private static final Logger log = LoggerFactory.getLogger(AbsDealsListener.class);
    private final CopyOnWriteArrayList<DealClosedEvent> receivedDeals = new CopyOnWriteArrayList<>();

    @KafkaListener(topics = KafkaTopics.DEALS_CLOSED, groupId = "${spring.kafka.consumer.group-id}")
    public void onDealClosed(DealClosedEvent event) {
        log.info("ABS received closed deal dealId={}, productType={}, approvedAmount={}, currency={}",
                event.dealId(), event.productType(), event.approvedAmount(), event.currency());
        receivedDeals.add(event);
    }

    public List<DealClosedEvent> getReceivedDeals() {
        return List.copyOf(receivedDeals);
    }

    public void clear() {
        receivedDeals.clear();
    }
}
