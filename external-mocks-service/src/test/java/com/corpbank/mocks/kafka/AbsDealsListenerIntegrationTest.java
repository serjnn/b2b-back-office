package com.corpbank.mocks.kafka;

import com.corpbank.common.domain.ProductType;
import com.corpbank.common.event.DealClosedEvent;
import com.corpbank.common.event.KafkaTopics;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.serializer.JsonSerializer;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "spring.kafka.consumer.auto-offset-reset=earliest"
})
@EmbeddedKafka(partitions = 1, topics = KafkaTopics.DEALS_CLOSED)
@DirtiesContext
class AbsDealsListenerIntegrationTest {

    @Autowired
    private EmbeddedKafkaBroker embeddedKafkaBroker;

    @Autowired
    private AbsDealsListener absDealsListener;

    @Test
    void shouldConsumeClosedDealEventAndExposeInMemoryList() {
        absDealsListener.clear();

        Map<String, Object> props = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, embeddedKafkaBroker.getBrokersAsString(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, JsonSerializer.class
        );
        KafkaTemplate<String, Object> template = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(props));

        DealClosedEvent event = new DealClosedEvent(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "b".repeat(64),
                ProductType.CREDIT_LINE,
                new BigDecimal("25000000.00"),
                "RUB",
                36,
                "MGR001",
                "ANL002",
                Instant.now()
        );

        template.send(KafkaTopics.DEALS_CLOSED, event.innHash(), event);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(absDealsListener.getReceivedDeals())
                        .hasSize(1)
                        .first()
                        .extracting(DealClosedEvent::dealId)
                        .isEqualTo(event.dealId())
        );
    }
}
