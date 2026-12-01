package com.corpbank.reporting;

import com.corpbank.common.security.CorpBankJwtSupport;
import com.corpbank.common.security.CorpBankPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "corp.security.jwt-hmac-secret=" + ReportingSecurityJwtIntegrationTest.JWT_SECRET
})
@AutoConfigureMockMvc
@Testcontainers
class ReportingSecurityJwtIntegrationTest {

    static final String JWT_SECRET = "corp-bank-reporting-jwt-test-secret-2026-min-32-bytes";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("corp_bank")
            .withUsername("corp_admin")
            .withPassword("testpass")
            .withInitScript("init-reporting-test-schema.sql");

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "reporting_user");
        registry.add("spring.datasource.password", () -> "R3p0rt_Read2026!");
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldRejectUnsignedHeadersVerifyJwtScopingAndLockDownActuator() throws Exception {
        DriverManagerDataSource adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(adminDs);

        UUID clientId = UUID.randomUUID();
        Instant now = Instant.now();
        jdbc.update("""
                INSERT INTO client_profile.clients
                (client_id, entity_type, inn, ogrn, okved_main, segment, risk_level, mdm_synced_at, created_at, version)
                VALUES (?, 'LEGAL_ENTITY', '7707083893', '1027700132195', '64.19', 'LARGE', 'LOW', ?, ?, 0)
                """, clientId, Timestamp.from(now), Timestamp.from(now));
        jdbc.update("""
                INSERT INTO client_profile.legal_entities (client_id, full_name, short_name, kpp, holding_id)
                VALUES (?, 'PAO JWT Corp', 'JWT Corp', '770701001', NULL)
                """, clientId);
        jdbc.update("""
                INSERT INTO deals.deals (
                    deal_id, client_id, inn_hash, product_type, requested_amount, approved_amount,
                    currency, term_months, status, verification_cycle_id, rejection_reason,
                    manager_tab_number, analyst_tab_number, created_at, updated_at, version
                ) VALUES (?, ?, 'hash1', 'CREDIT_LINE', ?, NULL, 'RUB', 12, 'DOCS_PENDING', 1, NULL, 'MGR_JWT_1', NULL, ?, ?, 0)
                """, UUID.randomUUID(), clientId, new BigDecimal("1000000.00"), Timestamp.from(now), Timestamp.from(now));
        jdbc.update("""
                INSERT INTO deals.deals (
                    deal_id, client_id, inn_hash, product_type, requested_amount, approved_amount,
                    currency, term_months, status, verification_cycle_id, rejection_reason,
                    manager_tab_number, analyst_tab_number, created_at, updated_at, version
                ) VALUES (?, ?, 'hash1', 'CREDIT_LINE', ?, NULL, 'RUB', 12, 'DOCS_PENDING', 1, NULL, 'MGR_JWT_2', NULL, ?, ?, 0)
                """, UUID.randomUUID(), clientId, new BigDecimal("2000000.00"), Timestamp.from(now), Timestamp.from(now));

        // Unsigned mock header rejected when local-mock-auth is inactive.
        mockMvc.perform(get("/api/v1/reports/funnel")
                        .header("X-User-Role", "ROLE_ADMIN"))
                .andExpect(status().isUnauthorized());

        String managerToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("mgr.jwt1", "MGR_JWT_1", Set.of("ROLE_MANAGER"), "CORP", false),
                Duration.ofMinutes(5));
        String auditorToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("aud.jwt", "AUD_JWT", Set.of("ROLE_AUDITOR"), "AUDIT", false),
                Duration.ofMinutes(5));
        String monitoringToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("prom", null, Set.of("ROLE_MONITORING"), "OPS", true),
                Duration.ofMinutes(5));

        mockMvc.perform(get("/api/v1/reports/funnel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalDeals").value(1));

        mockMvc.perform(get("/api/v1/reports/funnel")
                        .param("managerTabNumber", "MGR_JWT_2")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/reports/audit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/reports/audit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + auditorToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components").doesNotExist());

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
