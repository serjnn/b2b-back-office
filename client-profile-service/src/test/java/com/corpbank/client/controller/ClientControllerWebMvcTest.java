package com.corpbank.client.controller;

import com.corpbank.client.security.SecurityConfig;
import com.corpbank.client.service.ClientService;
import com.corpbank.common.validation.TaxIdChecksums;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ClientController.class)
@Import(SecurityConfig.class)
@ActiveProfiles("local-mock-auth")
class ClientControllerWebMvcTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private ClientService clientService;

    @Test
    void shouldReturnUnauthorizedWhenRoleHeaderIsMissing() throws Exception {
        mockMvc.perform(get("/api/v1/clients/7707083893"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void shouldValidatePolymorphicLegalEntityAndIeRequestsIncludingChecksums() throws Exception {
        String missingKppLegalEntity = """
                {
                  "entityType": "LEGAL_ENTITY",
                  "inn": "7707083893",
                  "ogrn": "1027700132195",
                  "fullName": "OOO Alpha",
                  "shortName": "Alpha",
                  "okvedMain": "62.01",
                  "segment": "CORPORATE"
                }
                """;

        mockMvc.perform(post("/api/v1/clients")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(missingKppLegalEntity))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("kpp"));

        String validOgrnip = TaxIdChecksums.computeOgrnip15("31877070838931");
        String wrongInnLengthIe = """
                {
                  "entityType": "IE",
                  "inn": "7707083893",
                  "ogrn": "%s",
                  "lastName": "Petrov",
                  "firstName": "Ivan",
                  "birthDate": "1988-03-15",
                  "okvedMain": "47.91",
                  "segment": "SME"
                }
                """.formatted(validOgrnip);

        mockMvc.perform(post("/api/v1/clients")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(wrongInnLengthIe))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("inn"));

        String badChecksumInn = """
                {
                  "entityType": "LEGAL_ENTITY",
                  "inn": "7707083894",
                  "ogrn": "1027700132195",
                  "kpp": "770701001",
                  "fullName": "OOO Alpha",
                  "shortName": "Alpha",
                  "okvedMain": "62.01",
                  "segment": "CORPORATE"
                }
                """;

        mockMvc.perform(post("/api/v1/clients")
                        .header("X-User-Role", "ROLE_MANAGER")
                        .header("X-User-Tab", "MGR001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badChecksumInn))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("inn"));
    }
}
