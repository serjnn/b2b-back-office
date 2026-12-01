package com.corpbank.reporting;

import com.corpbank.reporting.dto.FunnelReportResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("local-mock-auth")
@AutoConfigureMockMvc
@Testcontainers
class ReportingExportIntegrationTest {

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

    private static final int TOTAL_ROWS = 5000;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeAll
    static void seedFiveThousandDeals() {
        DriverManagerDataSource adminDs = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        JdbcTemplate jdbc = new JdbcTemplate(adminDs);

        UUID legalClientId = UUID.randomUUID();
        UUID ieClientId = UUID.randomUUID();
        Instant now = Instant.now();

        jdbc.update("""
                INSERT INTO client_profile.clients
                (client_id, entity_type, inn, ogrn, okved_main, segment, risk_level, mdm_synced_at, created_at, version)
                VALUES (?, 'LEGAL_ENTITY', '7707083893', '1027700132195', '64.19', 'LARGE', 'LOW', ?, ?, 0)
                """, legalClientId, Timestamp.from(now), Timestamp.from(now));
        jdbc.update("""
                INSERT INTO client_profile.legal_entities (client_id, full_name, short_name, kpp, holding_id)
                VALUES (?, 'PAO Sberbank Test Corp', 'Test Corp LLC', '770701001', NULL)
                """, legalClientId);

        jdbc.update("""
                INSERT INTO client_profile.clients
                (client_id, entity_type, inn, ogrn, okved_main, segment, risk_level, mdm_synced_at, created_at, version)
                VALUES (?, 'IE', '500100732259', '304500100012345', '47.11', 'SME', 'LOW', ?, ?, 0)
                """, ieClientId, Timestamp.from(now), Timestamp.from(now));
        jdbc.update("""
                INSERT INTO client_profile.individual_entrepreneurs
                (client_id, last_name, first_name, middle_name, birth_date)
                VALUES (?, 'Ivanov', 'Petr', 'Sergeevich', ?)
                """, ieClientId, Date.valueOf(LocalDate.of(1985, 4, 15)));

        List<Object[]> dealBatch = new ArrayList<>(TOTAL_ROWS);
        List<Object[]> historyBatch = new ArrayList<>(TOTAL_ROWS * 4);

        for (int i = 0; i < TOTAL_ROWS; i++) {
            boolean isLegal = i % 2 == 0;
            boolean isSlaBreached = i % 5 == 0;
            UUID dealId = UUID.randomUUID();
            UUID clientId = isLegal ? legalClientId : ieClientId;
            String status = switch (i % 3) {
                case 0 -> "CLOSED_WON";
                case 1 -> "UNDERWRITING";
                default -> "DOCS_PENDING";
            };
            String productType = isLegal ? "CREDIT_LINE" : "OVERDRAFT";

            // Non-breached: 24h DOCS_PENDING + 12h UNDERWRITING = 1.5 days; Breached: 60h DOCS_PENDING + 90h UW = 6.25 days
            Instant created = isSlaBreached
                    ? now.minus(150, ChronoUnit.HOURS)
                    : now.minus(36, ChronoUnit.HOURS);
            Instant afterDocs = isSlaBreached
                    ? created.plus(60, ChronoUnit.HOURS)
                    : created.plus(24, ChronoUnit.HOURS);
            Instant afterUw = isSlaBreached
                    ? afterDocs.plus(90, ChronoUnit.HOURS)
                    : afterDocs.plus(12, ChronoUnit.HOURS);

            BigDecimal reqAmount = BigDecimal.valueOf(1_000_000L + i * 1000L);
            BigDecimal appAmount = "CLOSED_WON".equals(status) ? reqAmount : null;

            String managerTab = (i / 2) % 2 == 0 ? "MGR001" : "MGR002";

            dealBatch.add(new Object[]{
                    dealId,
                    clientId,
                    "hash-" + (isLegal ? "le" : "ie"),
                    productType,
                    reqAmount,
                    appAmount,
                    "RUB",
                    12,
                    status,
                    1,
                    null,
                    managerTab,
                    "ANL001",
                    Timestamp.from(created),
                    Timestamp.from(afterUw),
                    0L
            });

            historyBatch.add(new Object[]{
                    UUID.randomUUID(), dealId, "NEW", "DOCS_PENDING", managerTab, Timestamp.from(created), "Created"
            });
            if (!"DOCS_PENDING".equals(status)) {
                historyBatch.add(new Object[]{
                        UUID.randomUUID(), dealId, "DOCS_PENDING", "UNDERWRITING", "SYSTEM", Timestamp.from(afterDocs), "UW"
                });
                if ("CLOSED_WON".equals(status)) {
                    historyBatch.add(new Object[]{
                            UUID.randomUUID(), dealId, "UNDERWRITING", "CLOSED_WON", "ANL001", Timestamp.from(afterUw), "Won"
                    });
                }
            }
        }

        jdbc.batchUpdate("""
                INSERT INTO deals.deals (
                    deal_id, client_id, inn_hash, product_type, requested_amount, approved_amount,
                    currency, term_months, status, verification_cycle_id, rejection_reason,
                    manager_tab_number, analyst_tab_number, created_at, updated_at, version
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, dealBatch);

        jdbc.batchUpdate("""
                INSERT INTO deals.deal_status_history (
                    history_id, deal_id, from_status, to_status, changed_by, changed_at, comment
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """, historyBatch);
    }

    @Test
    void shouldStreamFiveThousandRowsToXlsxVerifyFormattingAndSlaAndFunnel() throws Exception {
        mockMvc.perform(get("/api/v1/reports/deals/export"))
                .andExpect(status().isUnauthorized());

        MvcResult exportResult = mockMvc.perform(get("/api/v1/reports/deals/export")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL007"))
                .andExpect(status().isOk())
                .andReturn();

        byte[] xlsxBytes = exportResult.getResponse().getContentAsByteArray();
        assertThat(xlsxBytes.length).isGreaterThan(10_000);

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            Sheet sheet = workbook.getSheet("Deals Report");
            assertThat(sheet).isNotNull();
            assertThat(sheet.getPhysicalNumberOfRows()).isEqualTo(TOTAL_ROWS + 1);

            Row header = sheet.getRow(0);
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("Deal ID");
            assertThat(header.getCell(7).getStringCellValue()).isEqualTo("INN (Masked)");
            assertThat(header.getCell(8).getStringCellValue()).isEqualTo("Client Name");
            assertThat(header.getCell(9).getStringCellValue()).isEqualTo("KPP (or '-')");
            assertThat(header.getCell(11).getStringCellValue()).isEqualTo("Docs Stage Hours");
            assertThat(header.getCell(12).getStringCellValue()).isEqualTo("Underwriting Hours");
            assertThat(header.getCell(13).getStringCellValue()).isEqualTo("Total Cycle Days");
            assertThat(header.getCell(14).getStringCellValue()).isEqualTo("SLA Breached (YES/NO)");

            boolean sawLegalEntity = false;
            boolean sawIe = false;
            boolean sawSlaBreached = false;
            boolean sawSlaOk = false;

            for (int r = 1; r <= TOTAL_ROWS; r++) {
                Row row = sheet.getRow(r);
                String entityType = row.getCell(6).getStringCellValue();
                String maskedInn = row.getCell(7).getStringCellValue();
                String clientName = row.getCell(8).getStringCellValue();
                String kpp = row.getCell(9).getStringCellValue();
                String slaBreached = row.getCell(14).getStringCellValue();

                if ("LEGAL_ENTITY".equals(entityType)) {
                    sawLegalEntity = true;
                    assertThat(maskedInn).isEqualTo("7707******");
                    assertThat(clientName).isEqualTo("Test Corp LLC");
                    assertThat(kpp).isEqualTo("770701001");
                } else if ("IE".equals(entityType)) {
                    sawIe = true;
                    assertThat(maskedInn).isEqualTo("5001********");
                    assertThat(clientName).isEqualTo("Ivanov Petr Sergeevich");
                    assertThat(kpp).isEqualTo("-");
                }
                if ("YES".equals(slaBreached)) {
                    sawSlaBreached = true;
                } else if ("NO".equals(slaBreached)) {
                    sawSlaOk = true;
                }
            }

            assertThat(sawLegalEntity).isTrue();
            assertThat(sawIe).isTrue();
            assertThat(sawSlaBreached).isTrue();
            assertThat(sawSlaOk).isTrue();
        }

        // Verify export audit trail is restricted to ADMIN/AUDITOR and logged ANL007 with 5000 rows
        mockMvc.perform(get("/api/v1/reports/audit")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL007"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/reports/audit")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/reports/audit")
                        .header("X-User-Role", "ROLE_AUDITOR")
                        .header("X-User-Tab", "AUD001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].actor").value("ANL007"))
                .andExpect(jsonPath("$[0].rowsExported").value(TOTAL_ROWS));

        // Verify manager scoping on /deals/export and /funnel (IDOR isolation)
        MvcResult mgrExport = mockMvc.perform(get("/api/v1/reports/deals/export")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001"))
                .andExpect(status().isOk())
                .andReturn();
        try (XSSFWorkbook mgrWb = new XSSFWorkbook(new ByteArrayInputStream(mgrExport.getResponse().getContentAsByteArray()))) {
            Sheet mgrSheet = mgrWb.getSheet("Deals Report");
            assertThat(mgrSheet.getPhysicalNumberOfRows()).isEqualTo(TOTAL_ROWS / 2 + 1);
            for (int r = 1; r <= TOTAL_ROWS / 2; r++) {
                assertThat(mgrSheet.getRow(r).getCell(10).getStringCellValue()).isEqualTo("MGR001");
            }
        }

        mockMvc.perform(get("/api/v1/reports/deals/export")
                        .param("managerTabNumber", "MGR002")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001"))
                .andExpect(status().isForbidden());

        MvcResult mgrFunnelResult = mockMvc.perform(get("/api/v1/reports/funnel")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001"))
                .andExpect(status().isOk())
                .andReturn();
        FunnelReportResponse mgrFunnel = objectMapper.readValue(
                mgrFunnelResult.getResponse().getContentAsString(), FunnelReportResponse.class);
        assertThat(mgrFunnel.totalDeals()).isEqualTo(TOTAL_ROWS / 2);

        mockMvc.perform(get("/api/v1/reports/funnel")
                        .param("managerTabNumber", "MGR002")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001"))
                .andExpect(status().isForbidden());

        // Verify funnel SLA analytics for global analyst view
        MvcResult funnelResult = mockMvc.perform(get("/api/v1/reports/funnel")
                        .header("X-User-Role", "ROLE_ANALYST"))
                .andExpect(status().isOk())
                .andReturn();

        FunnelReportResponse funnel = objectMapper.readValue(
                funnelResult.getResponse().getContentAsString(), FunnelReportResponse.class);
        assertThat(funnel.totalDeals()).isEqualTo(TOTAL_ROWS);
        assertThat(funnel.countsByStatus()).containsKeys("CLOSED_WON", "UNDERWRITING", "DOCS_PENDING");
        assertThat(funnel.avgDocsStageHours()).isGreaterThan(20.0);
        assertThat(funnel.avgTotalCycleDays()).isGreaterThan(1.0);
        assertThat(funnel.slaBreachedCount()).isGreaterThan(0);
    }
}
