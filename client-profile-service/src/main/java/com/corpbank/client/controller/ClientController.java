package com.corpbank.client.controller;

import com.corpbank.client.dto.ClientCreateRequest;
import com.corpbank.client.dto.ClientResponse;
import com.corpbank.client.dto.ManagerAssignRequest;
import com.corpbank.client.service.ClientService;
import com.corpbank.common.pagination.CursorPageResponse;
import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.common.validation.ValidInn;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/clients")
@Validated
public class ClientController {

    private final ClientService clientService;

    public ClientController(ClientService clientService) {
        this.clientService = clientService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ClientResponse createClient(
            @Valid @RequestBody ClientCreateRequest request,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return clientService.createClient(request, principal);
    }

    @GetMapping("/{inn}")
    public ClientResponse getClientByInn(
            @PathVariable
            @Pattern(regexp = "^(\\d{10}|\\d{12})$", message = "INN must be 10 or 12 digits")
            @ValidInn
            String inn,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return clientService.getClientByInn(inn, principal);
    }

    @GetMapping("/id/{clientId}")
    public ClientResponse getClientById(
            @PathVariable UUID clientId,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return clientService.getClientById(clientId, principal);
    }

    @PutMapping("/{inn}/manager")
    @PreAuthorize("hasAnyRole('ANALYST', 'UNDERWRITER', 'ADMIN', 'SYSTEM')")
    public ClientResponse assignManager(
            @PathVariable
            @Pattern(regexp = "^(\\d{10}|\\d{12})$", message = "INN must be 10 or 12 digits")
            @ValidInn
            String inn,
            @Valid @RequestBody ManagerAssignRequest request,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return clientService.assignManager(inn, request, principal);
    }

    @GetMapping
    public CursorPageResponse<ClientResponse> listClients(
            @RequestParam(required = false) String managerTabNumber,
            @RequestParam(required = false) String segment,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return clientService.listClients(managerTabNumber, segment, cursor, limit, principal);
    }
}
