package com.corpbank.mocks.controller;

import com.corpbank.common.domain.CheckStatus;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import com.corpbank.mocks.dto.AntiFraudRequest;
import com.corpbank.mocks.dto.CryptoProVerifyRequest;
import com.corpbank.mocks.kafka.AbsDealsListener;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        MdmMockController.class,
        RiskMocksController.class,
        CryptoProMockController.class,
        AbsMockController.class
})
class MockControllersWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private AbsDealsListener absDealsListener;

    @Test
    void shouldReturnLegalEntityAndIeFromMdmAndRejectInvalidOrMissingInn() throws Exception {
        mockMvc.perform(get("/mock/mdm/organizations/7707083893"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value(EntityType.LEGAL_ENTITY.name()))
                .andExpect(jsonPath("$.kpp").value("770701001"))
                .andExpect(jsonPath("$.ogrn").value("1027707083893"));

        mockMvc.perform(get("/mock/mdm/organizations/770708389312"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entityType").value(EntityType.IE.name()))
                .andExpect(jsonPath("$.kpp").doesNotExist())
                .andExpect(jsonPath("$.lastName").value("Sokolov"));

        mockMvc.perform(get("/mock/mdm/organizations/7707080000"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(get("/mock/mdm/organizations/123"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void shouldReturnStopFactorsAndWarningsForSpecialInnSuffixes() throws Exception {
        mockMvc.perform(get("/mock/fns/check/7707083999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(CheckStatus.STOP_FACTOR.name()))
                .andExpect(jsonPath("$.accountFrozen").value(true));

        mockMvc.perform(get("/mock/fns/check/7707083893"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(CheckStatus.OK.name()));

        mockMvc.perform(get("/mock/spark/7707083555"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(CheckStatus.WARNING.name()))
                .andExpect(jsonPath("$.activeArbitrationsCount").value(4));

        mockMvc.perform(get("/mock/bki/7707083555"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(CheckStatus.OK.name()))
                .andExpect(jsonPath("$.overdueDebt").value(false));
    }

    @Test
    void shouldEvaluateAntiFraudAndSupportSimulatedErrorAndDelay() throws Exception {
        AntiFraudRequest request = new AntiFraudRequest(
                UUID.randomUUID(),
                "a".repeat(64),
                "7707083893",
                EntityType.LEGAL_ENTITY,
                ProductType.CREDIT_LINE,
                new BigDecimal("10000000.00")
        );

        mockMvc.perform(post("/mock/antifraud/evaluate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(CheckStatus.OK.name()));

        mockMvc.perform(post("/mock/antifraud/evaluate")
                        .header("X-Simulate-Error", "true")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503));
    }

    @Test
    void shouldVerifyCryptoProDetachedSignatures() throws Exception {
        String sha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
        CryptoProVerifyRequest valid = new CryptoProVerifyRequest(
                sha, Base64.getEncoder().encodeToString("signed".getBytes()), "7707083893");
        CryptoProVerifyRequest invalid = new CryptoProVerifyRequest(sha, "INVALID", "7707083893");

        mockMvc.perform(post("/mock/cryptopro/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(valid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));

        mockMvc.perform(post("/mock/cryptopro/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false));

        when(absDealsListener.getReceivedDeals()).thenReturn(List.of());
        mockMvc.perform(get("/mock/abs/received-deals"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }
}
