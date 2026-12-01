package com.corpbank.document;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.security.CorpBankJwtSupport;
import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.document.domain.Dossier;
import com.corpbank.document.repository.DossierRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.MongoDBContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "corp.security.jwt-hmac-secret=" + DocumentVaultSecurityJwtIntegrationTest.JWT_SECRET,
        "corp.dossier.cryptopro-base-url=http://localhost:8085",
        "corp.dossier.minio-endpoint=http://localhost:9000",
        "corp.dossier.minio-access-key=minio_test",
        "corp.dossier.minio-secret-key=minio_secret_test",
        "corp.dossier.minio-bucket=corp-dossiers-jwt-test",
        "spring.kafka.bootstrap-servers=localhost:9092",
        "spring.kafka.listener.auto-startup=false"
})
@AutoConfigureMockMvc
@Testcontainers
class DocumentVaultSecurityJwtIntegrationTest {

    static final String JWT_SECRET = "corp-bank-doc-vault-jwt-test-secret-2026-min-32-bytes";

    @Container
    static final MongoDBContainer MONGO = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", MONGO::getReplicaSetUrl);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DossierRepository dossierRepository;

    @Test
    void shouldRejectUnsignedHeadersVerifyJwtPrincipalAndLockDownActuator() throws Exception {
        UUID dealId = UUID.randomUUID();
        dossierRepository.save(new Dossier(
                dealId,
                UUID.randomUUID(),
                "hmac-jwt-" + dealId,
                EntityType.IE,
                ProductType.RKO,
                1,
                "MGR_JWT_OWNER",
                DealStatus.DOCS_PENDING,
                List.of("IE_PASSPORT", "EGRIP_EXTRACT")
        ));

        // Unsigned mock headers must fail with 401 when local-mock-auth profile is inactive.
        mockMvc.perform(get("/api/v1/dossiers/{dealId}", dealId)
                        .header("X-User-Role", "ROLE_ADMIN")
                        .header("X-User-Tab", "ADM001"))
                .andExpect(status().isUnauthorized());

        String ownerToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("mgr.owner", "MGR_JWT_OWNER", Set.of("ROLE_MANAGER"), "CORP", false),
                Duration.ofMinutes(5));
        String otherManagerToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("mgr.other", "MGR_JWT_OTHER", Set.of("ROLE_MANAGER"), "CORP", false),
                Duration.ofMinutes(5));
        String analystToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("analyst.one", "ANL_JWT", Set.of("ROLE_ANALYST"), "RISK", false),
                Duration.ofMinutes(5));
        String monitoringToken = CorpBankJwtSupport.mintToken(
                JWT_SECRET, "corpbank-sso",
                new CorpBankPrincipal("prom", null, Set.of("ROLE_MONITORING"), "OPS", true),
                Duration.ofMinutes(5));

        mockMvc.perform(get("/api/v1/dossiers/{dealId}", dealId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.managerTabNumber").value("MGR_JWT_OWNER"));

        mockMvc.perform(get("/api/v1/dossiers/{dealId}", dealId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + otherManagerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/dossiers/{dealId}", dealId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + analystToken))
                .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components").doesNotExist());

        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/actuator/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/actuator/metrics")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + monitoringToken))
                .andExpect(status().isOk());
    }
}
