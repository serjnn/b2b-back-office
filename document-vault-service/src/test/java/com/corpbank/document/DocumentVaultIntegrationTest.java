package com.corpbank.document;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.event.DealClosedEvent;
import com.corpbank.common.event.DealCreatedEvent;
import com.corpbank.common.event.DossierInvalidatedEvent;
import com.corpbank.common.event.DossierReadyEvent;
import com.corpbank.common.event.KafkaTopics;
import com.corpbank.document.config.DossierProperties;
import com.corpbank.document.domain.DocumentSlotStatus;
import com.corpbank.document.domain.DocumentVersionStatus;
import com.corpbank.document.domain.DossierStatus;
import com.corpbank.document.dto.DossierResponse;
import com.corpbank.document.repository.DossierRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.minio.MinioClient;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;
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
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "corp.dossier.cryptopro-base-url=http://localhost:${wiremock.server.port}",
        "corp.dossier.minio-access-key=minio_corp_admin",
        "corp.dossier.minio-secret-key=M1nI0_S3cr3t2026!",
        "corp.dossier.minio-bucket=corp-dossiers-test"
})
@ActiveProfiles("local-mock-auth")
@AutoConfigureMockMvc
@AutoConfigureWireMock(port = 0)
@Testcontainers
class DocumentVaultIntegrationTest {

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:7.0");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.8.0");

    @Container
    static final GenericContainer<?> MINIO = new GenericContainer<>("pgsty/minio:latest")
            .withExposedPorts(9000)
            .withEnv("MINIO_ROOT_USER", "minio_corp_admin")
            .withEnv("MINIO_ROOT_PASSWORD", "M1nI0_S3cr3t2026!")
            .withCommand("server", "/data")
            .waitingFor(Wait.forHttp("/minio/health/live").forPort(9000));

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", MONGO::getReplicaSetUrl);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("corp.dossier.minio-endpoint",
                () -> "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000));
    }

    @BeforeAll
    static void createTopics() throws Exception {
        try (AdminClient admin = AdminClient.create(
                Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(
                    new NewTopic(KafkaTopics.DEALS_EVENTS, 3, (short) 1),
                    new NewTopic(KafkaTopics.DEALS_EVENTS_DLT, 3, (short) 1),
                    new NewTopic(KafkaTopics.DEALS_CLOSED, 3, (short) 1),
                    new NewTopic(KafkaTopics.DOCUMENTS_EVENTS, 3, (short) 1),
                    new NewTopic(KafkaTopics.DOCUMENTS_EVENTS_DLT, 3, (short) 1)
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
    private DossierRepository dossierRepository;

    @Autowired
    private DossierProperties dossierProperties;

    @Autowired
    private MinioClient minioClient;

    @Test
    void shouldBindAllChecklistsFromYaml() {
        assertThat(dossierProperties.requiredDocTypes(EntityType.LEGAL_ENTITY, ProductType.BANK_GUARANTEE))
                .containsExactly("CHARTER", "BALANCE_SHEET", "CONTRACT_COPY");
        assertThat(dossierProperties.requiredDocTypes(EntityType.IE, ProductType.RKO))
                .containsExactly("IE_PASSPORT", "EGRIP_EXTRACT");
        assertThat(dossierProperties.requiredDocTypes(EntityType.IE, ProductType.CREDIT_LINE))
                .containsExactly("IE_PASSPORT", "EGRIP_EXTRACT", "TAX_DECLARATION");
    }

    @Test
    void shouldInitializeDossierIdempotentlyUploadToMinioTriggerReadyAndRevokeWithRollback() throws Exception {
        UUID dealId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        String innHash = "hmac-hash-" + dealId;

        mockMvc.perform(get("/api/v1/dossiers/{dealId}", dealId))
                .andExpect(status().isUnauthorized());

        DealCreatedEvent dealCreated = new DealCreatedEvent(
                UUID.randomUUID(),
                dealId,
                clientId,
                innHash,
                EntityType.LEGAL_ENTITY,
                ProductType.CREDIT_LINE,
                new BigDecimal("15000000.00"),
                "RUB",
                12,
                1,
                "MGR001",
                Instant.now()
        );

        // Send twice to confirm idempotent initialization by dealId
        kafkaTemplate.send(KafkaTopics.DEALS_EVENTS, innHash, dealCreated).get();
        kafkaTemplate.send(KafkaTopics.DEALS_EVENTS, innHash, dealCreated).get();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(dossierRepository.findByDealId(dealId)).isPresent()
        );
        assertThat(dossierRepository.findAll().stream().filter(d -> d.getDealId().equals(dealId)).count())
                .isEqualTo(1);

        mockMvc.perform(get("/api/v1/dossiers/{dealId}", dealId)
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dossierStatus").value("INCOMPLETE"))
                .andExpect(jsonPath("$.verificationCycleId").value(1))
                .andExpect(jsonPath("$.documents.length()").value(3));

        mockMvc.perform(put("/api/v1/dossiers/{dealId}/questionnaire", dealId)
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionnaire\":{\"hasBeneficiaries\":true,\"annualRevenue\":250000000}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questionnaire.hasBeneficiaries").value(true));

        stubCryptoProMock();

        byte[] charterBytes = "%PDF-1.4 Charter content v1".getBytes(StandardCharsets.UTF_8);
        byte[] balanceBytes = "%PDF-1.4 Balance sheet v1".getBytes(StandardCharsets.UTF_8);
        byte[] passportBytes = "%PDF-1.4 Director passport v1".getBytes(StandardCharsets.UTF_8);

        // Invalid signature must return 400 and leave dossier incomplete
        mockMvc.perform(multipart("/api/v1/dossiers/{dealId}/documents", dealId)
                        .file(new MockMultipartFile("file", "charter.pdf", "application/pdf", charterBytes))
                        .param("docType", "CHARTER")
                        .param("signatureBase64", "INVALID")
                        .param("signerInn", "7707083893")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Bad Request"));

        try (KafkaConsumer<String, Object> docConsumer = createDocumentEventsConsumer("doc-vault-it-consumer")) {
            docConsumer.subscribe(List.of(KafkaTopics.DOCUMENTS_EVENTS));

            uploadValidDoc(dealId, "CHARTER", "charter.pdf", charterBytes)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.dossierStatus").value("INCOMPLETE"));

            uploadValidDoc(dealId, "BALANCE_SHEET", "balance.pdf", balanceBytes)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.dossierStatus").value("INCOMPLETE"));

            MvcResult readyResult = uploadValidDoc(dealId, "DIRECTOR_PASSPORT", "passport.pdf", passportBytes)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.dossierStatus").value("READY"))
                    .andReturn();

            DossierResponse readyDossier = objectMapper.readValue(
                    readyResult.getResponse().getContentAsString(), DossierResponse.class);
            String charterV1ObjectKey = readyDossier.documents().stream()
                    .filter(s -> s.docType().equals("CHARTER"))
                    .findFirst().orElseThrow()
                    .versions().get(0).objectKey();

            // Verify binary persisted in MinIO and downloadable via REST
            StatObjectResponse statV1 = minioClient.statObject(StatObjectArgs.builder()
                    .bucket("corp-dossiers-test")
                    .object(charterV1ObjectKey)
                    .build());
            assertThat(statV1.size()).isEqualTo(charterBytes.length);

            mockMvc.perform(get("/api/v1/dossiers/{dealId}/documents/CHARTER", dealId)
                            .header("X-User-Role", "ROLE_ANALYST"))
                    .andExpect(status().isOk())
                    .andExpect(content().bytes(charterBytes));

            DossierReadyEvent readyEvent = pollForEvent(docConsumer, DossierReadyEvent.class, dealId);
            assertThat(readyEvent.verificationCycleId()).isEqualTo(1);
            assertThat(readyEvent.innHash()).isEqualTo(innHash);

            // Revoke CHARTER -> REVOKED in MongoDB, object KEPT in MinIO, cycle incremented, DossierInvalidatedEvent sent
            MvcResult revokeResult = mockMvc.perform(delete("/api/v1/dossiers/{dealId}/documents/CHARTER", dealId)
                            .param("reason", "Outdated charter page")
                            .header("X-User-Role", "ROLE_ANALYST"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.dossierStatus").value("INCOMPLETE"))
                    .andExpect(jsonPath("$.verificationCycleId").value(2))
                    .andReturn();

            DossierResponse revokedDossier = objectMapper.readValue(
                    revokeResult.getResponse().getContentAsString(), DossierResponse.class);
            var charterSlot = revokedDossier.documents().stream()
                    .filter(s -> s.docType().equals("CHARTER"))
                    .findFirst().orElseThrow();
            assertThat(charterSlot.currentStatus()).isEqualTo(DocumentSlotStatus.REVOKED);
            assertThat(charterSlot.versions().get(0).status()).isEqualTo(DocumentVersionStatus.REVOKED);
            assertThat(charterSlot.versions().get(0).revokedAt()).isNotNull();

            // Audit rule: MinIO object must NOT be deleted on revocation
            StatObjectResponse retainedV1 = minioClient.statObject(StatObjectArgs.builder()
                    .bucket("corp-dossiers-test")
                    .object(charterV1ObjectKey)
                    .build());
            assertThat(retainedV1.size()).isEqualTo(charterBytes.length);

            DossierInvalidatedEvent invalidatedEvent = pollForEvent(docConsumer, DossierInvalidatedEvent.class, dealId);
            assertThat(invalidatedEvent.revokedDocType()).isEqualTo("CHARTER");
            assertThat(invalidatedEvent.newVerificationCycleId()).isEqualTo(2);

            // Re-upload CHARTER v2 -> transitions back to READY with verificationCycleId=2
            byte[] charterV2Bytes = "%PDF-1.4 Charter content v2 updated".getBytes(StandardCharsets.UTF_8);
            MvcResult reReadyResult = uploadValidDoc(dealId, "CHARTER", "charter_v2.pdf", charterV2Bytes)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.dossierStatus").value("READY"))
                    .andExpect(jsonPath("$.verificationCycleId").value(2))
                    .andReturn();

            DossierResponse reReadyDossier = objectMapper.readValue(
                    reReadyResult.getResponse().getContentAsString(), DossierResponse.class);
            var updatedCharter = reReadyDossier.documents().stream()
                    .filter(s -> s.docType().equals("CHARTER"))
                    .findFirst().orElseThrow();
            assertThat(updatedCharter.versions()).hasSize(2);
            assertThat(updatedCharter.versions().get(0).status()).isEqualTo(DocumentVersionStatus.REVOKED);
            assertThat(updatedCharter.versions().get(1).version()).isEqualTo(2);
            assertThat(updatedCharter.versions().get(1).status()).isEqualTo(DocumentVersionStatus.VALIDATED);

            DossierReadyEvent cycle2ReadyEvent = pollForEvent(docConsumer, DossierReadyEvent.class, dealId);
            assertThat(cycle2ReadyEvent.verificationCycleId()).isEqualTo(2);
        }
    }

    @Test
    void shouldEnforceIdorDocTypePdfMagicBytesRevokedDownloadTerminalLockAndToctouCycleBump() throws Exception {
        UUID dealId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        String innHash = "hmac-sec-" + dealId;

        DealCreatedEvent dealCreated = new DealCreatedEvent(
                UUID.randomUUID(),
                dealId,
                clientId,
                innHash,
                EntityType.IE,
                ProductType.RKO,
                new BigDecimal("500000.00"),
                "RUB",
                6,
                1,
                "MGR_OWNER",
                Instant.now()
        );
        kafkaTemplate.send(KafkaTopics.DEALS_EVENTS, innHash, dealCreated).get();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(dossierRepository.findByDealId(dealId)).isPresent()
        );

        stubCryptoProMock();
        byte[] passportV1 = "%PDF-1.4 IE passport v1".getBytes(StandardCharsets.UTF_8);
        byte[] passportV2 = "%PDF-1.4 IE passport v2 TOCTOU swap".getBytes(StandardCharsets.UTF_8);
        byte[] egripBytes = "%PDF-1.4 EGRIP extract".getBytes(StandardCharsets.UTF_8);

        // Wrong manager and blank tab are blocked with 403 Forbidden (IDOR)
        mockMvc.perform(get("/api/v1/dossiers/{dealId}", dealId)
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR_INTRUDER"))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/v1/dossiers/{dealId}/questionnaire", dealId)
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR_INTRUDER")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionnaire\":{\"tamper\":true}}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(multipart("/api/v1/dossiers/{dealId}/documents", dealId)
                        .file(new MockMultipartFile("file", "passport.pdf", "application/pdf", passportV1))
                        .param("docType", "IE_PASSPORT")
                        .param("signatureBase64", "VALID_BASE64_SIG")
                        .param("signerInn", "7707083893")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR_INTRUDER"))
                .andExpect(status().isForbidden());

        // Unknown docType and non-PDF magic bytes rejected with 400 Bad Request
        mockMvc.perform(multipart("/api/v1/dossiers/{dealId}/documents", dealId)
                        .file(new MockMultipartFile("file", "passport.pdf", "application/pdf", passportV1))
                        .param("docType", "HACKED_DOC_TYPE")
                        .param("signatureBase64", "VALID_BASE64_SIG")
                        .param("signerInn", "7707083893")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR_OWNER"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(multipart("/api/v1/dossiers/{dealId}/documents", dealId)
                        .file(new MockMultipartFile("file", "fake.pdf", "application/pdf", "MZ_EXECUTABLE_NOT_PDF".getBytes(StandardCharsets.UTF_8)))
                        .param("docType", "IE_PASSPORT")
                        .param("signatureBase64", "VALID_BASE64_SIG")
                        .param("signerInn", "7707083893")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR_OWNER"))
                .andExpect(status().isBadRequest());

        try (KafkaConsumer<String, Object> consumer = createDocumentEventsConsumer("doc-vault-sec-consumer-" + dealId)) {
            consumer.subscribe(List.of(KafkaTopics.DOCUMENTS_EVENTS));

            uploadValidDoc(dealId, "IE_PASSPORT", "passport_v1.pdf", passportV1, "MGR_OWNER")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.dossierStatus").value("INCOMPLETE"));

            uploadValidDoc(dealId, "EGRIP_EXTRACT", "egrip.pdf", egripBytes, "MGR_OWNER")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.dossierStatus").value("READY"))
                    .andExpect(jsonPath("$.verificationCycleId").value(1));

            // TOCTOU swap: replacing required doc while READY bumps cycleId=2 and emits BOTH Invalidated + Ready events
            uploadValidDoc(dealId, "IE_PASSPORT", "passport_v2.pdf", passportV2, "MGR_OWNER")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.dossierStatus").value("READY"))
                    .andExpect(jsonPath("$.verificationCycleId").value(2));

            List<Object> collected = collectEventsForDeal(consumer, dealId, 3);
            assertThat(collected).anySatisfy(e -> {
                assertThat(e).isInstanceOf(DossierInvalidatedEvent.class);
                assertThat(((DossierInvalidatedEvent) e).newVerificationCycleId()).isEqualTo(2);
            });
            assertThat(collected).anySatisfy(e -> {
                assertThat(e).isInstanceOf(DossierReadyEvent.class);
                assertThat(((DossierReadyEvent) e).verificationCycleId()).isEqualTo(2);
            });
        }

        // Manager cannot request explicit ?version=1 (403); analyst CAN view historical v1
        mockMvc.perform(get("/api/v1/dossiers/{dealId}/documents/IE_PASSPORT", dealId)
                        .param("version", "1")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR_OWNER"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/dossiers/{dealId}/documents/IE_PASSPORT", dealId)
                        .param("version", "1")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(passportV1));

        // Manager cannot DELETE/revoke a document (403 @PreAuthorize)
        mockMvc.perform(delete("/api/v1/dossiers/{dealId}/documents/EGRIP_EXTRACT", dealId)
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR_OWNER"))
                .andExpect(status().isForbidden());

        // Analyst revokes EGRIP_EXTRACT -> default download without ?version must now fail with 409 Conflict
        mockMvc.perform(delete("/api/v1/dossiers/{dealId}/documents/EGRIP_EXTRACT", dealId)
                        .param("reason", "Stale extract")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationCycleId").value(3));

        mockMvc.perform(get("/api/v1/dossiers/{dealId}/documents/EGRIP_EXTRACT", dealId)
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR_OWNER"))
                .andExpect(status().isConflict());

        // DealClosedEvent locks dossier mutations with 409 Conflict
        kafkaTemplate.send(KafkaTopics.DEALS_CLOSED, innHash, new DealClosedEvent(
                UUID.randomUUID(),
                dealId,
                clientId,
                innHash,
                ProductType.RKO,
                new BigDecimal("500000.00"),
                "RUB",
                6,
                "MGR_OWNER",
                "ANL001",
                Instant.now()
        )).get();

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(dossierRepository.findByDealId(dealId))
                        .isPresent()
                        .get()
                        .extracting(com.corpbank.document.domain.Dossier::getDealStatus)
                        .isEqualTo(DealStatus.CLOSED_WON)
        );

        mockMvc.perform(put("/api/v1/dossiers/{dealId}/questionnaire", dealId)
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"questionnaire\":{\"postClose\":true}}"))
                .andExpect(status().isConflict());
    }

    private org.springframework.test.web.servlet.ResultActions uploadValidDoc(
            UUID dealId,
            String docType,
            String filename,
            byte[] content) throws Exception {
        return uploadValidDoc(dealId, docType, filename, content, "MGR001");
    }

    private org.springframework.test.web.servlet.ResultActions uploadValidDoc(
            UUID dealId,
            String docType,
            String filename,
            byte[] content,
            String tabNumber) throws Exception {
        return mockMvc.perform(multipart("/api/v1/dossiers/{dealId}/documents", dealId)
                        .file(new MockMultipartFile("file", filename, "application/pdf", content))
                        .param("docType", docType)
                        .param("signatureBase64", "VALID_BASE64_SIG")
                        .param("signerInn", "7707083893")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", tabNumber));
    }

    private void stubCryptoProMock() {
        stubFor(post(urlEqualTo("/mock/cryptopro/verify"))
                .withRequestBody(matchingJsonPath("$.signatureBase64", com.github.tomakehurst.wiremock.client.WireMock.equalTo("INVALID")))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "valid": false,
                                  "certificateThumbprint": null,
                                  "signerSubject": "INN=7707083893",
                                  "verifiedAt": "2026-12-01T12:00:00Z",
                                  "failureReason": "Detached CMS signature failed cryptographic check"
                                }
                                """)));

        stubFor(post(urlEqualTo("/mock/cryptopro/verify"))
                .withRequestBody(matchingJsonPath("$.signatureBase64", com.github.tomakehurst.wiremock.client.WireMock.equalTo("VALID_BASE64_SIG")))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "valid": true,
                                  "certificateThumbprint": "CP-TEST-THUMBPRINT",
                                  "signerSubject": "CN=CorpSigner, INN=7707083893",
                                  "verifiedAt": "2026-12-01T12:00:00Z",
                                  "failureReason": null
                                }
                                """)));
    }

    private KafkaConsumer<String, Object> createDocumentEventsConsumer(String groupId) {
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

    private <T> T pollForEvent(KafkaConsumer<String, Object> consumer, Class<T> eventType, UUID dealId) {
        List<T> matches = new ArrayList<>();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            ConsumerRecords<String, Object> records = consumer.poll(Duration.ofMillis(300));
            for (ConsumerRecord<String, Object> record : records) {
                Object value = record.value();
                if (eventType.isInstance(value)) {
                    T typed = eventType.cast(value);
                    if (typed instanceof DossierReadyEvent ready && ready.dealId().equals(dealId)) {
                        matches.add(typed);
                    } else if (typed instanceof DossierInvalidatedEvent inv && inv.dealId().equals(dealId)) {
                        matches.add(typed);
                    }
                }
            }
            assertThat(matches).isNotEmpty();
        });
        return matches.get(matches.size() - 1);
    }

    private List<Object> collectEventsForDeal(KafkaConsumer<String, Object> consumer, UUID dealId, int minCount) {
        List<Object> collected = new ArrayList<>();
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            ConsumerRecords<String, Object> records = consumer.poll(Duration.ofMillis(300));
            for (ConsumerRecord<String, Object> record : records) {
                Object value = record.value();
                if (value instanceof DossierReadyEvent ready && ready.dealId().equals(dealId)) {
                    collected.add(ready);
                } else if (value instanceof DossierInvalidatedEvent inv && inv.dealId().equals(dealId)) {
                    collected.add(inv);
                }
            }
            assertThat(collected).hasSizeGreaterThanOrEqualTo(minCount);
        });
        return collected;
    }
}
