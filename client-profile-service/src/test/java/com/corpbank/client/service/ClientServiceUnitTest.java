package com.corpbank.client.service;

import com.corpbank.client.dto.ClientResponse;
import com.corpbank.client.dto.MdmOrganizationDto;
import com.corpbank.client.feign.MdmFeignClient;
import com.corpbank.client.service.ClientExceptions.ClientAccessDeniedException;
import com.corpbank.client.service.ClientExceptions.ExternalMdmException;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.security.CorpBankPrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClientServiceUnitTest {

    @Mock
    private ClientPersistenceService persistenceService;
    @Mock
    private ClientCardCacheService cacheService;
    @Mock
    private MdmFeignClient mdmFeignClient;

    @InjectMocks
    private ClientService clientService;

    @Test
    void shouldReturnFromRedisCacheWithoutHittingDbOrMdm() {
        ClientResponse cached = sampleLegalEntity("7707083893", "MGR001");
        when(cacheService.get("7707083893")).thenReturn(Optional.of(cached));

        ClientResponse result = clientService.getClientByInn("7707083893", CorpBankPrincipal.ofUser("ROLE_MANAGER", "MGR001"));

        assertThat(result).isEqualTo(cached);
        verify(persistenceService, never()).findByInn(any());
        verify(mdmFeignClient, never()).getOrganization(any());
    }

    @Test
    void shouldBlockIdorEvenOnRedisCacheHit() {
        ClientResponse cached = sampleLegalEntity("7707083893", "MGR001");
        when(cacheService.get("7707083893")).thenReturn(Optional.of(cached));

        assertThatThrownBy(() ->
                clientService.getClientByInn("7707083893", CorpBankPrincipal.ofUser("ROLE_MANAGER", "MGR999")))
                .isInstanceOf(ClientAccessDeniedException.class);
    }

    @Test
    void shouldFallbackToMdmOnCacheAndDbMissThenPersistAndCache() {
        when(cacheService.get("7707083893")).thenReturn(Optional.empty());
        when(persistenceService.findByInn("7707083893")).thenReturn(Optional.empty());

        MdmOrganizationDto mdmDto = new MdmOrganizationDto(
                "7707083893", EntityType.LEGAL_ENTITY, "1027700132195", "770701001",
                "OOO Corp", "Corp", null, null, null, null, "62.01", "CORPORATE", "LOW");
        ClientResponse persisted = sampleLegalEntity("7707083893", null);

        when(mdmFeignClient.getOrganization("7707083893")).thenReturn(mdmDto);
        when(persistenceService.upsertFromMdm(eq(mdmDto), eq(null))).thenReturn(persisted);

        ClientResponse result = clientService.getClientByInn("7707083893", CorpBankPrincipal.ofUser("ROLE_ANALYST", "ANL001"));

        assertThat(result).isEqualTo(persisted);
        verify(cacheService).put(persisted);
    }

    @Test
    void shouldRejectIncompleteOrInvalidMdmPayloadBeforePersisting() {
        when(cacheService.get("7707083893")).thenReturn(Optional.empty());
        when(persistenceService.findByInn("7707083893")).thenReturn(Optional.empty());

        MdmOrganizationDto invalidMdm = new MdmOrganizationDto(
                "7707083893", EntityType.LEGAL_ENTITY, "1027700132195", null,
                null, "Corp", null, null, null, null, "62.01", "CORPORATE", "LOW");
        when(mdmFeignClient.getOrganization("7707083893")).thenReturn(invalidMdm);

        assertThatThrownBy(() ->
                clientService.getClientByInn("7707083893", CorpBankPrincipal.ofUser("ROLE_ANALYST", "ANL001")))
                .isInstanceOf(ExternalMdmException.class);
        verify(persistenceService, never()).upsertFromMdm(any(), any());
    }

    @Test
    void shouldRejectListingAnotherManagersClients() {
        assertThatThrownBy(() ->
                clientService.listClients("MGR002", null, null, 20, CorpBankPrincipal.ofUser("ROLE_MANAGER", "MGR001")))
                .isInstanceOf(ClientAccessDeniedException.class);
    }

    private ClientResponse sampleLegalEntity(String inn, String managerTab) {
        return new ClientResponse(
                UUID.randomUUID(), EntityType.LEGAL_ENTITY, inn, "1027700132195", "770701001",
                "OOO Test", "Test", null, null, null, null, null, null,
                "62.01", "CORPORATE", "LOW", managerTab, "CORP_HQ", Instant.now(), Instant.now(), 0L
        );
    }
}
