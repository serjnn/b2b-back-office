package com.corpbank.integration;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.domain.CheckStatus;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.domain.VerificationVerdict;
import com.corpbank.common.event.DossierInvalidatedEvent;
import com.corpbank.common.event.DossierReadyEvent;
import com.corpbank.common.event.KafkaTopics;
import com.corpbank.common.event.VerificationCompletedEvent;
import com.corpbank.integration.repository.VerificationAuditRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.contract.wiremock.AutoConfigureWireMock;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.exactly;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.reset;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "corp.verification.external-mocks-base-url=http://localhost:${wiremock.server.port}",
        "corp.verification.client-profile-base-url=http://localhost:${wiremock.server.port}",
        "corp.verification.deal-application-base-url=http://localhost:${wiremock.server.port}",
        "resilience4j.timelimiter.configs.default.timeout-duration=700ms",
        "resilience4j.circuitbreaker.configs.default.minimum-number-of-calls=2",
        "resilience4j.circuitbreaker.configs.default.sliding-window-size=4",
        "resilience4j.circuitbreaker.configs.default.failure-rate-threshold=50"
})
@ActiveProfiles("local-mock-auth")
@AutoConfigureMockMvc
@AutoConfigureWireMock(port = 0)
@Testcontainers
class IntegrationGatewayIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("corp_bank")
            .withUsername("corp_admin")
            .withPassword("testpass")
            .withInitScript("init-test-schema.sql");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine")
            .withExposedPorts(6379)
            .withCommand("redis-server", "--requirepass", "R3d1s_C@che2026!")
            .waitingFor(Wait.forListeningPort());

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.8.0");

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "&currentSchema=audit");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "R3d1s_C@che2026!");
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @BeforeAll
    static void createTopics() throws Exception {
        try (AdminClient admin = AdminClient.create(
                Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic(KafkaTopics.DOCUMENTS_EVENTS, 3, (short) 1),
                    new NewTopic(KafkaTopics.DOCUMENTS_EVENTS_DLT, 3, (short) 1),
                    new NewTopic(KafkaTopics.VERIFICATION_RESULTS, 3, (short) 1),
                    new NewTopic(KafkaTopics.VERIFICATION_RESULTS_DLT, 3, (short) 1)
            )).all().get();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    private VerificationAuditRepository auditRepository;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @BeforeEach
    void resetWireMockAndCircuitBreakers() {
        reset();
        circuitBreakerRegistry.getAllCircuitBreakers().forEach(CircuitBreaker::transitionToClosedState);
    }

    @Test
    void shouldVerifyInParallelCacheEntityChecksOnlyNeverCacheAntiFraudAndEnforceAuditIdor() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID dealId1 = UUID.randomUUID();
        UUID dealId2 = UUID.randomUUID();
        UUID eventId1 = UUID.randomUUID();
        UUID eventId2 = UUID.randomUUID();
        String inn = "7707083893";
        String innHash = "hmac-happy-" + UUID.randomUUID();

        stubClientAndDeal(clientId, inn, dealId1, "10000000.00", "MGR001");
        stubClientAndDeal(clientId, inn, dealId2, "12000000.00", "MGR002");
        stubCleanExternalChecks(inn);

        try (KafkaConsumer<String, Object> resultsConsumer = createResultsConsumer("ig-happy-it")) {
            resultsConsumer.subscribe(List.of(KafkaTopics.VERIFICATION_RESULTS));

            DossierReadyEvent event1 = new DossierReadyEvent(
                    eventId1, dealId1, clientId, innHash, EntityType.LEGAL_ENTITY, ProductType.CREDIT_LINE, 1, Instant.now());
            kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, innHash, event1).get();

            VerificationCompletedEvent completed1 = pollForVerdict(resultsConsumer, dealId1);
            assertThat(completed1.verdict()).isEqualTo(VerificationVerdict.AUTO_APPROVE);
            assertThat(completed1.checkResults()).containsEntry(CheckSource.FNS, CheckStatus.OK)
                    .containsEntry(CheckSource.SPARK, CheckStatus.OK)
                    .containsEntry(CheckSource.BKI, CheckStatus.OK)
                    .containsEntry(CheckSource.ANTIFRAUD, CheckStatus.OK);

            assertThat(auditRepository.findByDealIdOrderByCreatedAtAsc(dealId1)).hasSize(4);
            assertThat(redisTemplate.hasKey("idemp:verify:" + eventId1)).isTrue();
            assertThat(redisTemplate.hasKey("ext:cache:FNS:" + innHash)).isTrue();
            assertThat(redisTemplate.hasKey("ext:cache:SPARK:" + innHash)).isTrue();
            assertThat(redisTemplate.hasKey("ext:cache:BKI:" + innHash)).isTrue();
            // F-01: ANTIFRAUD must NEVER be cached by innHash.
            assertThat(redisTemplate.hasKey("ext:cache:ANTIFRAUD:" + innHash)).isFalse();

            // Audit REST endpoint verification + strict manager IDOR check.
            mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/verifications/{dealId}", dealId1))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/verifications/{dealId}", dealId1)
                            .header("X-User-Role", "ROLE_MANAGER")
                            .header("X-User-Tab", "MGR999"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/verifications/{dealId}", dealId1)
                            .header("X-User-Role", "ROLE_MANAGER")
                            .header("X-User-Tab", "MGR001"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(4));
            mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/verifications/{dealId}", dealId1)
                            .header("X-User-Role", "ROLE_ANALYST"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(4));

            // Duplicate eventId1 must be acked and skipped via Redis SETNX idempotency.
            kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, innHash, event1).get();
            // Second distinct deal for SAME innHash -> hits FNS/SPARK/BKI cache, but MUST still invoke Anti-Fraud live!
            DossierReadyEvent event2 = new DossierReadyEvent(
                    eventId2, dealId2, clientId, innHash, EntityType.LEGAL_ENTITY, ProductType.CREDIT_LINE, 1, Instant.now());
            kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, innHash, event2).get();

            VerificationCompletedEvent completed2 = pollForVerdict(resultsConsumer, dealId2);
            assertThat(completed2.verdict()).isEqualTo(VerificationVerdict.AUTO_APPROVE);
            assertThat(auditRepository.findByDealIdOrderByCreatedAtAsc(dealId2)).hasSize(4);
            assertThat(auditRepository.findByDealIdOrderByCreatedAtAsc(dealId1)).hasSize(4);

            // Entity registries called ONCE; Anti-Fraud called TWICE (once per deal).
            verify(exactly(1), getRequestedFor(urlEqualTo("/mock/fns/check/" + inn)));
            verify(exactly(1), getRequestedFor(urlEqualTo("/mock/spark/" + inn)));
            verify(exactly(1), getRequestedFor(urlEqualTo("/mock/bki/" + inn)));
            verify(exactly(2), postRequestedFor(urlEqualTo("/mock/antifraud/evaluate"))
                    .withRequestBody(matchingJsonPath("$.innHash", com.github.tomakehurst.wiremock.client.WireMock.equalTo(innHash))));
        }
    }

    @Test
    void shouldTriggerStopFactorFor600MDealEvenAfterClean100KDealForSameInn() throws Exception {
        UUID clientId = UUID.randomUUID();
        UUID smallDealId = UUID.randomUUID();
        UUID hugeDealId = UUID.randomUUID();
        String inn = "7707083893";
        String innHash = "hmac-amount-bypass-" + UUID.randomUUID();

        stubClientAndDeal(clientId, inn, smallDealId, "100000.00", "MGR001");
        stubClientAndDeal(clientId, inn, hugeDealId, "600000000.00", "MGR001");
        stubCleanFnsSparkBki(inn);

        stubFor(post(urlEqualTo("/mock/antifraud/evaluate"))
                .withRequestBody(matchingJsonPath("$.dealId", com.github.tomakehurst.wiremock.client.WireMock.equalTo(smallDealId.toString())))
                .willReturn(aResponse().withHeader("Content-Type", "application/json")
                        .withBody("{\"dealId\":\"" + smallDealId + "\",\"status\":\"OK\",\"riskScore\":10,\"reason\":\"Clean 100K\"}")));

        stubFor(post(urlEqualTo("/mock/antifraud/evaluate"))
                .withRequestBody(matchingJsonPath("$.dealId", com.github.tomakehurst.wiremock.client.WireMock.equalTo(hugeDealId.toString())))
                .willReturn(aResponse().withHeader("Content-Type", "application/json")
                        .withBody("{\"dealId\":\"" + hugeDealId + "\",\"status\":\"STOP_FACTOR\",\"riskScore\":95,\"reason\":\"Amount exceeds 500M threshold\"}")));

        try (KafkaConsumer<String, Object> resultsConsumer = createResultsConsumer("ig-antifraud-gate1")) {
            resultsConsumer.subscribe(List.of(KafkaTopics.VERIFICATION_RESULTS));

            kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, innHash, new DossierReadyEvent(
                    UUID.randomUUID(), smallDealId, clientId, innHash, EntityType.LEGAL_ENTITY, ProductType.CREDIT_LINE, 1, Instant.now())).get();
            VerificationCompletedEvent smallResult = pollForVerdict(resultsConsumer, smallDealId);
            assertThat(smallResult.verdict()).isEqualTo(VerificationVerdict.AUTO_APPROVE);

            kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, innHash, new DossierReadyEvent(
                    UUID.randomUUID(), hugeDealId, clientId, innHash, EntityType.LEGAL_ENTITY, ProductType.CREDIT_LINE, 1, Instant.now())).get();
            VerificationCompletedEvent hugeResult = pollForVerdict(resultsConsumer, hugeDealId);
            assertThat(hugeResult.verdict()).isEqualTo(VerificationVerdict.AUTO_REJECT);
            assertThat(hugeResult.checkResults().get(CheckSource.ANTIFRAUD)).isEqualTo(CheckStatus.STOP_FACTOR);
        }
    }

    @Test
    void shouldTriggerTimeLimiterAndOpenCircuitBreakerFallbackAndRejectStopFactor() throws Exception {
        UUID clientSlow = UUID.randomUUID();
        String innSlow = "7707083111";
        stubCleanFnsSparkBki(innSlow);

        kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, "inv-key", new DossierInvalidatedEvent(
                UUID.randomUUID(), UUID.randomUUID(), "inv-key", "CHARTER", 2, "Revoked", Instant.now())).get();

        UUID dealSlow1 = UUID.randomUUID();
        String hashSlow1 = "hmac-slow-1-" + UUID.randomUUID();
        stubClientAndDeal(clientSlow, innSlow, dealSlow1, "5000000.00", "MGR001");
        stubFor(post(urlEqualTo("/mock/antifraud/evaluate"))
                .withRequestBody(matchingJsonPath("$.innHash", com.github.tomakehurst.wiremock.client.WireMock.equalTo(hashSlow1)))
                .willReturn(aResponse()
                        .withFixedDelay(1500)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"dealId\":\"" + dealSlow1 + "\",\"status\":\"OK\",\"riskScore\":10,\"reason\":\"Late\"}")));

        UUID dealSlow2 = UUID.randomUUID();
        String hashSlow2 = "hmac-slow-2-" + UUID.randomUUID();
        stubClientAndDeal(clientSlow, innSlow, dealSlow2, "5000000.00", "MGR001");
        stubFor(post(urlEqualTo("/mock/antifraud/evaluate"))
                .withRequestBody(matchingJsonPath("$.innHash", com.github.tomakehurst.wiremock.client.WireMock.equalTo(hashSlow2)))
                .willReturn(aResponse().withStatus(503)));

        UUID dealSlow3 = UUID.randomUUID();
        String hashSlow3 = "hmac-slow-3-" + UUID.randomUUID();
        stubClientAndDeal(clientSlow, innSlow, dealSlow3, "5000000.00", "MGR001");

        try (KafkaConsumer<String, Object> resultsConsumer = createResultsConsumer("ig-resilience-it")) {
            resultsConsumer.subscribe(List.of(KafkaTopics.VERIFICATION_RESULTS));

            kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, hashSlow1, new DossierReadyEvent(
                    UUID.randomUUID(), dealSlow1, clientSlow, hashSlow1, EntityType.LEGAL_ENTITY, ProductType.OVERDRAFT, 1, Instant.now())).get();

            VerificationCompletedEvent slowResult1 = pollForVerdict(resultsConsumer, dealSlow1);
            assertThat(slowResult1.verdict()).isEqualTo(VerificationVerdict.MANUAL_REVIEW);
            assertThat(slowResult1.checkResults().get(CheckSource.ANTIFRAUD)).isEqualTo(CheckStatus.DEGRADED_FALLBACK);
            assertThat(redisTemplate.hasKey("ext:cache:ANTIFRAUD:" + hashSlow1)).isFalse();

            kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, hashSlow2, new DossierReadyEvent(
                    UUID.randomUUID(), dealSlow2, clientSlow, hashSlow2, EntityType.LEGAL_ENTITY, ProductType.OVERDRAFT, 1, Instant.now())).get();

            VerificationCompletedEvent slowResult2 = pollForVerdict(resultsConsumer, dealSlow2);
            assertThat(slowResult2.verdict()).isEqualTo(VerificationVerdict.MANUAL_REVIEW);
            assertThat(slowResult2.checkResults().get(CheckSource.ANTIFRAUD)).isEqualTo(CheckStatus.DEGRADED_FALLBACK);

            CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("antifraud");
            await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN));

            kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, hashSlow3, new DossierReadyEvent(
                    UUID.randomUUID(), dealSlow3, clientSlow, hashSlow3, EntityType.LEGAL_ENTITY, ProductType.OVERDRAFT, 1, Instant.now())).get();

            VerificationCompletedEvent slowResult3 = pollForVerdict(resultsConsumer, dealSlow3);
            assertThat(slowResult3.verdict()).isEqualTo(VerificationVerdict.MANUAL_REVIEW);
            assertThat(slowResult3.checkResults().get(CheckSource.ANTIFRAUD)).isEqualTo(CheckStatus.DEGRADED_FALLBACK);
            verify(exactly(0), postRequestedFor(urlEqualTo("/mock/antifraud/evaluate"))
                    .withRequestBody(matchingJsonPath("$.innHash", com.github.tomakehurst.wiremock.client.WireMock.equalTo(hashSlow3))));

            cb.transitionToClosedState();
            UUID clientStop = UUID.randomUUID();
            UUID dealStop = UUID.randomUUID();
            String innStop = "7707083999";
            String hashStop = "hmac-stop-" + UUID.randomUUID();
            stubClientAndDeal(clientStop, innStop, dealStop, "5000000.00", "MGR001");
            stubFor(get(urlEqualTo("/mock/fns/check/" + innStop))
                    .willReturn(aResponse().withHeader("Content-Type", "application/json")
                            .withBody("{\"inn\":\"" + innStop + "\",\"status\":\"STOP_FACTOR\",\"active\":false,\"hasTaxArrears\":true,\"accountFrozen\":true,\"details\":\"Freeze\"}")));
            stubFor(get(urlEqualTo("/mock/spark/" + innStop))
                    .willReturn(aResponse().withHeader("Content-Type", "application/json")
                            .withBody("{\"inn\":\"" + innStop + "\",\"status\":\"WARNING\",\"activeArbitrationsCount\":3,\"riskSummary\":\"Claims\"}")));
            stubFor(get(urlEqualTo("/mock/bki/" + innStop))
                    .willReturn(aResponse().withHeader("Content-Type", "application/json")
                            .withBody("{\"inn\":\"" + innStop + "\",\"status\":\"OK\",\"creditScore\":810,\"overdueDebt\":false,\"riskSummary\":\"Clean\"}")));
            stubFor(post(urlEqualTo("/mock/antifraud/evaluate"))
                    .withRequestBody(matchingJsonPath("$.innHash", com.github.tomakehurst.wiremock.client.WireMock.equalTo(hashStop)))
                    .willReturn(aResponse().withHeader("Content-Type", "application/json")
                            .withBody("{\"dealId\":\"" + dealStop + "\",\"status\":\"OK\",\"riskScore\":10,\"reason\":\"Clean\"}")));

            kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, hashStop, new DossierReadyEvent(
                    UUID.randomUUID(), dealStop, clientStop, hashStop, EntityType.LEGAL_ENTITY, ProductType.CREDIT_LINE, 1, Instant.now())).get();

            VerificationCompletedEvent stopResult = pollForVerdict(resultsConsumer, dealStop);
            assertThat(stopResult.verdict()).isEqualTo(VerificationVerdict.AUTO_REJECT);
        }
    }

    private void stubClientAndDeal(UUID clientId, String inn, UUID dealId, String amount, String managerTab) {
        stubFor(get(urlEqualTo("/api/v1/clients/id/" + clientId))
                .willReturn(aResponse().withHeader("Content-Type", "application/json")
                        .withBody("{\"clientId\":\"" + clientId + "\",\"entityType\":\"LEGAL_ENTITY\",\"inn\":\"" + inn + "\"}")));
        stubFor(get(urlEqualTo("/api/v1/deals/" + dealId))
                .willReturn(aResponse().withHeader("Content-Type", "application/json")
                        .withBody("{\"dealId\":\"" + dealId + "\",\"clientId\":\"" + clientId + "\",\"productType\":\"CREDIT_LINE\",\"requestedAmount\":" + amount + ",\"managerTabNumber\":\"" + managerTab + "\"}")));
    }

    private void stubCleanFnsSparkBki(String inn) {
        stubFor(get(urlEqualTo("/mock/fns/check/" + inn))
                .willReturn(aResponse().withHeader("Content-Type", "application/json")
                        .withBody("{\"inn\":\"" + inn + "\",\"status\":\"OK\",\"active\":true,\"hasTaxArrears\":false,\"accountFrozen\":false,\"details\":\"OK\"}")));
        stubFor(get(urlEqualTo("/mock/spark/" + inn))
                .willReturn(aResponse().withHeader("Content-Type", "application/json")
                        .withBody("{\"inn\":\"" + inn + "\",\"status\":\"OK\",\"activeArbitrationsCount\":0,\"riskSummary\":\"OK\"}")));
        stubFor(get(urlEqualTo("/mock/bki/" + inn))
                .willReturn(aResponse().withHeader("Content-Type", "application/json")
                        .withBody("{\"inn\":\"" + inn + "\",\"status\":\"OK\",\"creditScore\":850,\"overdueDebt\":false,\"riskSummary\":\"OK\"}")));
    }

    private void stubCleanExternalChecks(String inn) {
        stubCleanFnsSparkBki(inn);
        stubFor(post(urlEqualTo("/mock/antifraud/evaluate"))
                .willReturn(aResponse().withHeader("Content-Type", "application/json")
                        .withBody("{\"dealId\":\"" + UUID.randomUUID() + "\",\"status\":\"OK\",\"riskScore\":12,\"reason\":\"Clean\"}")));
    }

    private KafkaConsumer<String, Object> createResultsConsumer(String groupId) {
        return new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, groupId,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, JsonDeserializer.class,
                JsonDeserializer.TRUSTED_PACKAGES, "com.corpbank.common.event",
                JsonDeserializer.USE_TYPE_INFO_HEADERS, true
        ));
    }

    private VerificationCompletedEvent pollForVerdict(KafkaConsumer<String, Object> consumer, UUID dealId) {
        final VerificationCompletedEvent[] found = new VerificationCompletedEvent[1];
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            ConsumerRecords<String, Object> records = consumer.poll(Duration.ofMillis(300));
            for (ConsumerRecord<String, Object> record : records) {
                if (record.value() instanceof VerificationCompletedEvent event && event.dealId().equals(dealId)) {
                    found[0] = event;
                }
            }
            assertThat(found[0]).isNotNull();
        });
        return found[0];
    }
}
