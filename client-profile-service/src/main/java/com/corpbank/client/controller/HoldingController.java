package com.corpbank.client.controller;

import com.corpbank.client.dto.HoldingCreateRequest;
import com.corpbank.client.dto.HoldingResponse;
import com.corpbank.client.service.ClientPersistenceService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/holdings")
public class HoldingController {

    private final ClientPersistenceService persistenceService;

    public HoldingController(ClientPersistenceService persistenceService) {
        this.persistenceService = persistenceService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN', 'ANALYST')")
    public HoldingResponse createHolding(@Valid @RequestBody HoldingCreateRequest request) {
        return persistenceService.createHolding(request);
    }

    @GetMapping
    public List<HoldingResponse> listHoldings() {
        return persistenceService.listHoldings();
    }
}
