package com.corpbank.deal;

import com.corpbank.common.security.CorpBankJwtSupport;
import com.corpbank.common.security.CorpBankPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.contract.wiremock.AutoConfigureWireMock;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "corp.security.jwt-hmac-secret=" + DealSecurityJwtIntegrationTest.JWT_SECRET,
        "corp.deals.client-profile-base-url=http://localhost:${wiremock.server.port}",
        "corp.deals.hmac-pepper=test-pepper-2026",
        "spring.kafka.listener.auto-startup=false"
})
@AutoConfigureMockMvc
@AutoConfigureWireMock(port = 0)
@Testcontainers
class DealSecurityJwtIntegrationTest {

    static final String JWT_SECRET = "corp-bank-deal-jwt-test-secret-2026-min-32-bytes";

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

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldRejectUnsignedHeaderSpoofingPropagateS2sJwtAndLockDownActuator() throws Exception {
        UUID clientId = UUID.randomUUID();
        stubFor(get(urlEqualTo("/api/v1/clients/id/" + clientId))
                .withHeader(HttpHeaders.AUTHORIZATION, matching("Bearer .+"))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "clientId": "%s",
                                  "entityType": "LEGAL_ENTITY",
                                  "inn": "7707083893",
                                  "activeManagerTabNumber": "MGR_JWT"
                                }
                                """.formatted(clientId))));

        // Spoofed header rejected with 401 when local-mock-auth is inactive.
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/deals")
                        .header("X-User-Role", "ROLE_ADMIN"))
                .andExpect(status().isUnauthorized());

        String managerToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("mgr.jwt", "MGR_JWT", Set.of("ROLE_MANAGER"), "CORP", false),
                Duration.ofMinutes(5));
        String monitoringToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("prom", null, Set.of("ROLE_MONITORING"), "OPS", true),
                Duration.ofMinutes(5));

        mockMvc.perform(post("/api/v1/deals")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken)
                        .header("Idempotency-Key", "jwt-deal-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "clientId": "%s",
                                  "productType": "CREDIT_LINE",
                                  "requestedAmount": 5000000.00,
                                  "currency": "RUB",
                                  "termMonths": 12
                                }
                                """.formatted(clientId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.managerTabNumber").value("MGR_JWT"));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/actuator/health"))
                .andExpect(status().isOk());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/actuator/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/actuator/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + monitoringToken))
                .andExpect(status().isOk());
    }
}
