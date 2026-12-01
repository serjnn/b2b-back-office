package com.corpbank.client;

import com.corpbank.common.security.CorpBankJwtSupport;
import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.common.validation.TaxIdChecksums;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.Set;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "corp.security.jwt-hmac-secret=" + ClientSecurityJwtIntegrationTest.JWT_SECRET
})
@AutoConfigureMockMvc
@Testcontainers
class ClientSecurityJwtIntegrationTest {

    static final String JWT_SECRET = "corp-bank-client-jwt-test-secret-2026-32-bytes";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("corp_bank")
            .withUsername("corp_admin")
            .withPassword("testpass")
            .withInitScript("init-test-schema.sql");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine")
            .withCommand("redis-server", "--requirepass", "testredispass")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> POSTGRES.getJdbcUrl() + "&currentSchema=client_profile");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "testredispass");
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldRejectUnsignedHeaderSpoofingAndAuthenticateSignedJwtAndLockDownActuator() throws Exception {
        // Unsigned X-User-Role headers MUST be rejected in default (non-local-mock-auth) profile.
        mockMvc.perform(get("/api/v1/clients")
                        .header("X-User-Role", "ROLE_ADMIN")
                        .header("X-User-Tab", "ADM001"))
                .andExpect(status().isUnauthorized());

        // Signed JWT works and binds CorpBankPrincipal claims.
        String managerToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET,
                "corpbank-sso",
                new CorpBankPrincipal("mgr.jwt", "MGR_JWT_1", Set.of("ROLE_MANAGER"), "CORP-MSK", false),
                Duration.ofMinutes(5)
        );
        String monitoringToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET,
                "corpbank-sso",
                new CorpBankPrincipal("prom-scraper", null, Set.of("ROLE_MONITORING"), "OPS", true),
                Duration.ofMinutes(5)
        );

        String inn = TaxIdChecksums.computeInn10("772011223");
        String ogrn = TaxIdChecksums.computeOgrn13("102772011223");
        String createLeJson = """
                {
                  "entityType": "LEGAL_ENTITY",
                  "inn": "%s",
                  "ogrn": "%s",
                  "kpp": "772001001",
                  "fullName": "OOO JWT Auth Corp",
                  "shortName": "JWT Corp",
                  "okvedMain": "62.01",
                  "segment": "CORPORATE"
                }
                """.formatted(inn, ogrn);

        mockMvc.perform(post("/api/v1/clients")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createLeJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.activeManagerTabNumber").value("MGR_JWT_1"));

        // Actuator health is public (without detailed info), while metrics require MONITORING/ADMIN.
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/actuator/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/actuator/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + monitoringToken))
                .andExpect(status().isOk());
    }
}
