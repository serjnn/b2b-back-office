package com.corpbank.integration;

import com.corpbank.common.security.CorpBankJwtSupport;
import com.corpbank.common.security.CorpBankPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.contract.wiremock.AutoConfigureWireMock;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "corp.security.jwt-hmac-secret=" + IntegrationGatewaySecurityJwtIntegrationTest.JWT_SECRET,
        "corp.verification.external-mocks-base-url=http://localhost:${wiremock.server.port}",
        "corp.verification.client-profile-base-url=http://localhost:${wiremock.server.port}",
        "corp.verification.deal-application-base-url=http://localhost:${wiremock.server.port}",
        "spring.kafka.listener.auto-startup=false"
})
@AutoConfigureMockMvc
@AutoConfigureWireMock(port = 0)
@Testcontainers
class IntegrationGatewaySecurityJwtIntegrationTest {

    static final String JWT_SECRET = "corp-bank-ig-jwt-test-secret-2026-min-32-bytes";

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

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldRejectHeaderSpoofingAndEnforceJwtIdorAndActuatorLockdown() throws Exception {
        UUID dealId = UUID.randomUUID();
        stubFor(get(urlEqualTo("/api/v1/deals/" + dealId))
                .willReturn(aResponse().withHeader("Content-Type", "application/json")
                        .withBody("{\"dealId\":\"" + dealId + "\",\"clientId\":\"" + UUID.randomUUID() + "\",\"productType\":\"CREDIT_LINE\",\"requestedAmount\":1000000,\"managerTabNumber\":\"MGR001\"}")));

        // Spoofed headers rejected with 401 when local-mock-auth is disabled.
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/verifications/{dealId}", dealId)
                        .header("X-User-Role", "ROLE_ADMIN"))
                .andExpect(status().isUnauthorized());

        String otherManagerToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("mgr2", "MGR999", Set.of("ROLE_MANAGER"), "CORP", false),
                Duration.ofMinutes(5));
        String ownerManagerToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("mgr1", "MGR001", Set.of("ROLE_MANAGER"), "CORP", false),
                Duration.ofMinutes(5));
        String monitoringToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("prom", null, Set.of("ROLE_MONITORING"), "OPS", true),
                Duration.ofMinutes(5));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/verifications/{dealId}", dealId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherManagerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/verifications/{dealId}", dealId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerManagerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/actuator/health"))
                .andExpect(status().isOk());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/actuator/prometheus"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/actuator/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerManagerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/actuator/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + monitoringToken))
                .andExpect(status().isOk());
    }
}
