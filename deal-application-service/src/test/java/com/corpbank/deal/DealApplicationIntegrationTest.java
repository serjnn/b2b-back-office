package com.corpbank.deal;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.domain.CheckStatus;
import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.domain.VerificationVerdict;
import com.corpbank.common.event.DossierInvalidatedEvent;
import com.corpbank.common.event.DossierReadyEvent;
import com.corpbank.common.event.KafkaTopics;
import com.corpbank.common.event.VerificationCompletedEvent;
import com.corpbank.common.pagination.CursorPageResponse;
import com.corpbank.deal.domain.OutboxStatus;
import com.corpbank.deal.dto.DealResponse;
import com.corpbank.deal.repository.DealRepository;
import com.corpbank.deal.repository.OutboxEventRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.contract.wiremock.AutoConfigureWireMock;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "corp.deals.client-profile-base-url=http://localhost:${wiremock.server.port}",
        "corp.deals.hmac-pepper=test-pepper-2026"
})
@ActiveProfiles("local-mock-auth")
@AutoConfigureMockMvc
@AutoConfigureWireMock(port = 0)
@Testcontainers
class DealApplicationIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("corp_bank")
            .withUsername("corp_admin")
            .withPassword("testpass")
            .withInitScript("init-test-schema.sql");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.8.0");

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "&currentSchema=deals");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @BeforeAll
    static void createKafkaTopics() throws Exception {
        try (AdminClient admin = AdminClient.create(
                Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic(KafkaTopics.DEALS_EVENTS, 3, (short) 1),
                    new NewTopic(KafkaTopics.DOCUMENTS_EVENTS, 3, (short) 1),
                    new NewTopic(KafkaTopics.VERIFICATION_RESULTS, 3, (short) 1),
                    new NewTopic(KafkaTopics.DEALS_CLOSED, 3, (short) 1)
            )).all().get();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private DealRepository dealRepository;

    @Test
    void shouldDeliverOutboxEnforceFsmRolesFourEyesOptimisticLockAndRejectStaleCycle() throws Exception {
        UUID clientId = UUID.randomUUID();
        stubClientLookup(clientId, "7707083893", "MGR001");

        String createDealJson = """
                {
                  "clientId": "%s",
                  "productType": "CREDIT_LINE",
                  "requestedAmount": 10000000.00,
                  "currency": "RUB",
                  "termMonths": 24
                }
                """.formatted(clientId);

        String idempotencyKey = "idem-" + UUID.randomUUID();
        MvcResult createResult = mockMvc.perform(post("/api/v1/deals")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createDealJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DOCS_PENDING"))
                .andExpect(jsonPath("$.verificationCycleId").value(1))
                .andReturn();

        DealResponse created = objectMapper.readValue(createResult.getResponse().getContentAsString(), DealResponse.class);
        assertThat(created.innHash()).hasSize(64).doesNotContain("7707083893");

        // Idempotent replay with same key & payload returns 200 OK with the exact same dealId.
        mockMvc.perform(post("/api/v1/deals")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createDealJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dealId").value(created.dealId().toString()));

        // Reusing same Idempotency-Key with different payload returns 409 Conflict.
        mockMvc.perform(post("/api/v1/deals")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .header("Idempotency-Key", idempotencyKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createDealJson.replace("10000000.00", "20000000.00")))
                .andExpect(status().isConflict());

        // Missing Idempotency-Key returns 400 Bad Request.
        mockMvc.perform(post("/api/v1/deals")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createDealJson))
                .andExpect(status().isBadRequest());

        // Gate 1: Manager CANNOT bypass verification via REST API (DOCS_PENDING -> VERIFICATION).
        mockMvc.perform(patch("/api/v1/deals/" + created.dealId() + "/status")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"VERIFICATION\",\"expectedVersion\":" + created.version() + "}"))
                .andExpect(status().isForbidden());

        // Missing expectedVersion must return 400 Bad Request.
        mockMvc.perform(patch("/api/v1/deals/" + created.dealId() + "/status")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"REJECTED\",\"rejectionReason\":\"Withdrawn\"}"))
                .andExpect(status().isBadRequest());

        // Verify Transactional Outbox relays DealCreatedEvent with HMAC partition key (never raw INN).
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(outboxEventRepository.findAll())
                        .anyMatch(e -> e.getAggregateId().equals(created.dealId())
                                && e.getStatus() == OutboxStatus.SENT
                                && e.getPartitionKey().equals(created.innHash()))
        );

        try (KafkaConsumer<String, String> consumer = createRawStringConsumer("test-outbox-verifier")) {
            consumer.subscribe(List.of(KafkaTopics.DEALS_EVENTS));
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(300));
                boolean found = false;
                for (ConsumerRecord<String, String> rec : records) {
                    if (rec.value().contains(created.dealId().toString())) {
                        assertThat(rec.key()).isEqualTo(created.innHash());
                        assertThat(rec.value()).doesNotContain("7707083893");
                        found = true;
                    }
                }
                assertThat(found).isTrue();
            });
        }

        // Send DossierReadyEvent (cycle 1) -> deal transitions to VERIFICATION.
        kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, created.innHash(),
                new DossierReadyEvent(UUID.randomUUID(), created.dealId(), clientId, created.innHash(),
                        EntityType.LEGAL_ENTITY, ProductType.CREDIT_LINE, 1, Instant.now())).get();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mockMvc.perform(get("/api/v1/deals/" + created.dealId())
                                .header("X-User-Role", "ROLE_ANALYST")
                                .header("X-User-Tab", "ANL001"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("VERIFICATION"))
        );

        // Send VerificationCompletedEvent (MANUAL_REVIEW, cycle 1) -> deal moves to UNDERWRITING.
        kafkaTemplate.send(KafkaTopics.VERIFICATION_RESULTS, created.innHash(),
                new VerificationCompletedEvent(UUID.randomUUID(), created.dealId(), created.innHash(), 1,
                        VerificationVerdict.MANUAL_REVIEW,
                        Map.of(CheckSource.FNS, CheckStatus.OK, CheckSource.SPARK, CheckStatus.WARNING),
                        "SPARK warning", Instant.now())).get();

        MvcResult uwResult = await().atMost(Duration.ofSeconds(10)).until(() -> {
            MvcResult res = mockMvc.perform(get("/api/v1/deals/" + created.dealId())
                            .header("X-User-Role", "ROLE_ANALYST")
                            .header("X-User-Tab", "ANL001"))
                    .andReturn();
            DealResponse current = objectMapper.readValue(res.getResponse().getContentAsString(), DealResponse.class);
            return current.status() == DealStatus.UNDERWRITING ? res : null;
        }, org.hamcrest.Matchers.notNullValue());
        DealResponse uwDeal = objectMapper.readValue(uwResult.getResponse().getContentAsString(), DealResponse.class);

        // Gate 1: Manager CANNOT self-approve UNDERWRITING -> SIGNING (403); 4-eyes blocks analyst with same tab MGR001.
        mockMvc.perform(patch("/api/v1/deals/" + created.dealId() + "/status")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"SIGNING\",\"expectedVersion\":" + uwDeal.version() + "}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/v1/deals/" + created.dealId() + "/status")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"SIGNING\",\"expectedVersion\":" + uwDeal.version() + "}"))
                .andExpect(status().isForbidden());

        // Saga Compensation: DossierInvalidatedEvent rolls UNDERWRITING back to DOCS_PENDING and increments cycle to 2.
        kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, created.innHash(),
                new DossierInvalidatedEvent(UUID.randomUUID(), created.dealId(), created.innHash(),
                        "CHARTER", 2, "Charter revoked", Instant.now())).get();

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mockMvc.perform(get("/api/v1/deals/" + created.dealId())
                                .header("X-User-Role", "ROLE_ANALYST")
                                .header("X-User-Tab", "ANL001"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.status").value("DOCS_PENDING"))
                        .andExpect(jsonPath("$.verificationCycleId").value(2))
        );

        // Out-of-order protection: stale VerificationCompletedEvent with cycleId=1 must be ignored.
        kafkaTemplate.send(KafkaTopics.VERIFICATION_RESULTS, created.innHash(),
                new VerificationCompletedEvent(UUID.randomUUID(), created.dealId(), created.innHash(), 1,
                        VerificationVerdict.AUTO_APPROVE,
                        Map.of(CheckSource.FNS, CheckStatus.OK),
                        "Stale event from cycle 1", Instant.now())).get();

        Thread.sleep(800);
        mockMvc.perform(get("/api/v1/deals/" + created.dealId())
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DOCS_PENDING"))
                .andExpect(jsonPath("$.verificationCycleId").value(2));

        // Cycle 2 passes verification -> AUTO_APPROVE -> SIGNING.
        kafkaTemplate.send(KafkaTopics.DOCUMENTS_EVENTS, created.innHash(),
                new DossierReadyEvent(UUID.randomUUID(), created.dealId(), clientId, created.innHash(),
                        EntityType.LEGAL_ENTITY, ProductType.CREDIT_LINE, 2, Instant.now())).get();

        kafkaTemplate.send(KafkaTopics.VERIFICATION_RESULTS, created.innHash(),
                new VerificationCompletedEvent(UUID.randomUUID(), created.dealId(), created.innHash(), 2,
                        VerificationVerdict.AUTO_APPROVE,
                        Map.of(CheckSource.FNS, CheckStatus.OK),
                        "All checks OK", Instant.now())).get();

        MvcResult signingResult = await().atMost(Duration.ofSeconds(10)).until(() -> {
            MvcResult res = mockMvc.perform(get("/api/v1/deals/" + created.dealId())
                            .header("X-User-Role", "ROLE_ANALYST")
                            .header("X-User-Tab", "ANL001"))
                    .andReturn();
            DealResponse current = objectMapper.readValue(res.getResponse().getContentAsString(), DealResponse.class);
            return current.status() == DealStatus.SIGNING ? res : null;
        }, org.hamcrest.Matchers.notNullValue());

        DealResponse signingDeal = objectMapper.readValue(signingResult.getResponse().getContentAsString(), DealResponse.class);

        // approvedAmount > requestedAmount must fail with 400 Bad Request.
        mockMvc.perform(patch("/api/v1/deals/" + created.dealId() + "/status")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "targetStatus": "CLOSED_WON",
                                  "expectedVersion": %d,
                                  "approvedAmount": 99000000.00
                                }
                                """.formatted(signingDeal.version())))
                .andExpect(status().isBadRequest());

        // Analyst cannot close deal in SIGNING; assigned manager MGR001 can.
        String closeBody = """
                {
                  "targetStatus": "CLOSED_WON",
                  "expectedVersion": %d,
                  "approvedAmount": 9500000.00,
                  "comment": "Signed by client"
                }
                """.formatted(signingDeal.version());

        mockMvc.perform(patch("/api/v1/deals/" + created.dealId() + "/status")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(closeBody))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/v1/deals/" + created.dealId() + "/status")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(closeBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED_WON"));

        // Stale PATCH with old expectedVersion returns 409 Conflict.
        mockMvc.perform(patch("/api/v1/deals/" + created.dealId() + "/status")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(closeBody))
                .andExpect(status().isConflict());

        // Non-existent client returns 422 Unprocessable Entity.
        UUID missingClient = UUID.randomUUID();
        stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/api/v1/clients/id/" + missingClient))
                .willReturn(aResponse().withStatus(404)));
        mockMvc.perform(post("/api/v1/deals")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .header("Idempotency-Key", "missing-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "clientId": "%s",
                                  "productType": "CREDIT_LINE",
                                  "requestedAmount": 1000000.00,
                                  "currency": "RUB",
                                  "termMonths": 12
                                }
                                """.formatted(missingClient)))
                .andExpect(status().isUnprocessableEntity());

        // Cursor pagination check.
        MvcResult pageRes = mockMvc.perform(get("/api/v1/deals")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001")
                        .param("status", "CLOSED_WON")
                        .param("limit", "10"))
                .andExpect(status().isOk())
                .andReturn();
        CursorPageResponse<DealResponse> page = objectMapper.readValue(
                pageRes.getResponse().getContentAsString(), new TypeReference<>() {
                });
        assertThat(page.items()).extracting(DealResponse::dealId).contains(created.dealId());
        assertThat(dealRepository.findById(created.dealId())).isPresent();
    }

    private void stubClientLookup(UUID clientId, String inn, String managerTab) {
        stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/api/v1/clients/id/" + clientId))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "clientId": "%s",
                                  "entityType": "LEGAL_ENTITY",
                                  "inn": "%s",
                                  "activeManagerTabNumber": "%s"
                                }
                                """.formatted(clientId, inn, managerTab))));
    }

    private KafkaConsumer<String, String> createRawStringConsumer(String groupId) {
        return new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, groupId,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class
        ));
    }
}
