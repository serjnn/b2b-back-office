package com.corpbank.client;

import com.corpbank.client.dto.ClientResponse;
import com.corpbank.client.repository.ManagerAssignmentRepository;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.pagination.CursorPageResponse;
import com.corpbank.common.validation.TaxIdChecksums;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.contract.wiremock.AutoConfigureWireMock;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "corp.client.mdm-base-url=http://localhost:${wiremock.server.port}"
})
@ActiveProfiles("local-mock-auth")
@AutoConfigureMockMvc
@AutoConfigureWireMock(port = 0)
@Testcontainers
class ClientProfileIntegrationTest {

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

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private ManagerAssignmentRepository managerAssignmentRepository;

    private Statistics statistics;

    @BeforeEach
    void resetStats() {
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
    }

    @Test
    void shouldEnforceIdorAndPopulateRedisViaMdmFallback() throws Exception {
        String inn = TaxIdChecksums.computeInn10("770711122");
        String ogrn = TaxIdChecksums.computeOgrn13("102770711122");
        String createLeJson = """
                {
                  "entityType": "LEGAL_ENTITY",
                  "inn": "%s",
                  "ogrn": "%s",
                  "kpp": "770701001",
                  "fullName": "OOO Alpha Holding",
                  "shortName": "Alpha",
                  "okvedMain": "62.01",
                  "segment": "CORPORATE"
                }
                """.formatted(inn, ogrn);

        mockMvc.perform(post("/api/v1/clients")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createLeJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entityType").value("LEGAL_ENTITY"))
                .andExpect(jsonPath("$.activeManagerTabNumber").value("MGR001"));

        // IDOR attempt by another manager must be rejected even though record is cached in Redis.
        mockMvc.perform(get("/api/v1/clients/" + inn)
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR999"))
                .andExpect(status().isForbidden());

        // Assigned manager succeeds with zero DB queries via Redis cache.
        statistics.clear();
        mockMvc.perform(get("/api/v1/clients/" + inn)
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kpp").value("770701001"));
        assertThat(statistics.getPrepareStatementCount()).isZero();

        // MDM fallback on missing INN via WireMock with valid Russian INN & OGRN checksums.
        String mdmInn = TaxIdChecksums.computeInn10("770899900");
        String mdmOgrn = TaxIdChecksums.computeOgrn13("102770899900");
        stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(urlEqualTo("/mock/mdm/organizations/" + mdmInn))
                .willReturn(aResponse()
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "inn": "%s",
                                  "entityType": "LEGAL_ENTITY",
                                  "ogrn": "%s",
                                  "kpp": "770801001",
                                  "fullName": "OOO MDM Synced",
                                  "shortName": "MDM Synced",
                                  "okvedMain": "64.19",
                                  "segment": "CORPORATE",
                                  "riskLevel": "LOW"
                                }
                                """.formatted(mdmInn, mdmOgrn))));

        mockMvc.perform(get("/api/v1/clients/" + mdmInn)
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shortName").value("MDM Synced"))
                .andExpect(jsonPath("$.mdmSyncedAt").isNotEmpty());

        assertThat(redisTemplate.hasKey("client:card:" + mdmInn)).isTrue();

        // Second lookup must hit Redis and NOT call MDM again.
        mockMvc.perform(get("/api/v1/clients/" + mdmInn)
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001"))
                .andExpect(status().isOk());

        verify(1, getRequestedFor(urlEqualTo("/mock/mdm/organizations/" + mdmInn)));
    }

    @Test
    void shouldReassignManagerRepeatedlyAndUnderConcurrencyWithoutPartialIndexCollision() throws Exception {
        String inn = TaxIdChecksums.computeInn10("771234567");
        String ogrn = TaxIdChecksums.computeOgrn13("102771234567");
        String createJson = """
                {
                  "entityType": "LEGAL_ENTITY",
                  "inn": "%s",
                  "ogrn": "%s",
                  "kpp": "771201001",
                  "fullName": "OOO Reassignment Test",
                  "shortName": "Reassign",
                  "okvedMain": "62.01",
                  "segment": "CORPORATE"
                }
                """.formatted(inn, ogrn);

        MvcResult createRes = mockMvc.perform(post("/api/v1/clients")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createJson))
                .andExpect(status().isCreated())
                .andReturn();
        ClientResponse created = objectMapper.readValue(createRes.getResponse().getContentAsString(), ClientResponse.class);

        // Sequential reassignments must deactivate old rows before inserting new active row.
        mockMvc.perform(put("/api/v1/clients/{inn}/manager", inn)
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"managerTabNumber\":\"MGR002\",\"departmentCode\":\"CORP-SPB\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeManagerTabNumber").value("MGR002"))
                .andExpect(jsonPath("$.activeDepartmentCode").value("CORP-SPB"));

        mockMvc.perform(put("/api/v1/clients/{inn}/manager", inn)
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"managerTabNumber\":\"MGR003\",\"departmentCode\":\"CORP-MSK\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeManagerTabNumber").value("MGR003"));

        // Old manager MGR001 must immediately lose access.
        mockMvc.perform(get("/api/v1/clients/{inn}", inn)
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001"))
                .andExpect(status().isForbidden());

        // Concurrent reassignments must serialize safely via PESSIMISTIC_WRITE without uq_active_manager_per_client errors.
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<Integer>> tasks = new ArrayList<>();
            for (int i = 1; i <= 6; i++) {
                final String tab = "MGR_CONC_" + i;
                tasks.add(() -> mockMvc.perform(put("/api/v1/clients/{inn}/manager", inn)
                                .header("X-User-Role", "ROLE_ADMIN")
                                .header("X-User-Tab", "ADM001")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"managerTabNumber\":\"" + tab + "\",\"departmentCode\":\"CORP-HQ\"}"))
                        .andReturn().getResponse().getStatus());
            }
            List<Future<Integer>> results = pool.invokeAll(tasks);
            for (Future<Integer> future : results) {
                assertThat(future.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(managerAssignmentRepository.findActiveByClientIds(List.of(created.clientId()))).hasSize(1);
    }

    @Test
    void shouldRejectValidationErrorsWith400AndEnforceHoldingRbac() throws Exception {
        String inn = TaxIdChecksums.computeInn10("771999111");
        String ogrn = TaxIdChecksums.computeOgrn13("102771999111");
        String tooLongShortName = "A".repeat(300);

        String oversizedJson = """
                {
                  "entityType": "LEGAL_ENTITY",
                  "inn": "%s",
                  "ogrn": "%s",
                  "kpp": "771901001",
                  "fullName": "OOO Valid Full Name",
                  "shortName": "%s",
                  "okvedMain": "62.01",
                  "segment": "CORPORATE"
                }
                """.formatted(inn, ogrn, tooLongShortName);

        mockMvc.perform(post("/api/v1/clients")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(oversizedJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("shortName"));

        // Managers cannot create holdings; analysts can, and unknown headCompanyId yields 404.
        mockMvc.perform(post("/api/v1/holdings")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"holdingName\":\"Alpha Group\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/holdings")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"holdingName\":\"Alpha Group\",\"headCompanyId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/holdings")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"holdingName\":\"Alpha Group\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.holdingName").value("Alpha Group"));
    }

    @Test
    void shouldPaginateWithCursorWithoutNPlusOneQueries() throws Exception {
        for (int i = 1; i <= 5; i++) {
            String ieInn = TaxIdChecksums.computeInn12("500100200" + i);
            String ieOgrn = TaxIdChecksums.computeOgrnip15("3185001002003" + i);
            String ieJson = """
                    {
                      "entityType": "IE",
                      "inn": "%s",
                      "ogrn": "%s",
                      "lastName": "Ivanov%d",
                      "firstName": "Sergey",
                      "birthDate": "1986-07-10",
                      "okvedMain": "47.91",
                      "segment": "SME_BATCH"
                    }
                    """.formatted(ieInn, ieOgrn, i);

            mockMvc.perform(post("/api/v1/clients")
                            .header("X-User-Role", "ROLE_MANAGER")
                            .header("X-User-Tab", "MGR_PAGE")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(ieJson))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.entityType").value(EntityType.IE.name()));
        }

        statistics.clear();
        MvcResult page1Result = mockMvc.perform(get("/api/v1/clients")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001")
                        .param("managerTabNumber", "MGR_PAGE")
                        .param("segment", "SME_BATCH")
                        .param("limit", "2"))
                .andExpect(status().isOk())
                .andReturn();

        // Expect O(1) SQL statements: 1 keyset query + 1 batch manager_assignments fetch (never N+1).
        assertThat(statistics.getPrepareStatementCount()).isLessThanOrEqualTo(2);

        CursorPageResponse<ClientResponse> page1 = objectMapper.readValue(
                page1Result.getResponse().getContentAsString(),
                new TypeReference<>() {
                });
        assertThat(page1.items()).hasSize(2);
        assertThat(page1.hasNext()).isTrue();
        assertThat(page1.nextCursor()).isNotBlank();

        MvcResult page2Result = mockMvc.perform(get("/api/v1/clients")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001")
                        .param("managerTabNumber", "MGR_PAGE")
                        .param("segment", "SME_BATCH")
                        .param("cursor", page1.nextCursor())
                        .param("limit", "2"))
                .andExpect(status().isOk())
                .andReturn();

        CursorPageResponse<ClientResponse> page2 = objectMapper.readValue(
                page2Result.getResponse().getContentAsString(),
                new TypeReference<>() {
                });
        assertThat(page2.items()).hasSize(2);
        assertThat(page2.hasNext()).isTrue();

        MvcResult page3Result = mockMvc.perform(get("/api/v1/clients")
                        .header("X-User-Role", "ROLE_ANALYST")
                        .header("X-User-Tab", "ANL001")
                        .param("managerTabNumber", "MGR_PAGE")
                        .param("segment", "SME_BATCH")
                        .param("cursor", page2.nextCursor())
                        .param("limit", "2"))
                .andExpect(status().isOk())
                .andReturn();

        CursorPageResponse<ClientResponse> page3 = objectMapper.readValue(
                page3Result.getResponse().getContentAsString(),
                new TypeReference<>() {
                });
        assertThat(page3.items()).hasSize(1);
        assertThat(page3.hasNext()).isFalse();

        Set<UUID> allIds = new HashSet<>();
        page1.items().forEach(c -> allIds.add(c.clientId()));
        page2.items().forEach(c -> allIds.add(c.clientId()));
        page3.items().forEach(c -> allIds.add(c.clientId()));
        assertThat(allIds).hasSize(5);
    }
}
