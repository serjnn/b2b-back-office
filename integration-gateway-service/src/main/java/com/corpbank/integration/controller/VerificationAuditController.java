package com.corpbank.integration.controller;

import com.corpbank.integration.dto.VerificationAuditResponse;
import com.corpbank.integration.service.AuditPersistenceService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/verifications")
public class VerificationAuditController {

    private final AuditPersistenceService auditPersistenceService;

    public VerificationAuditController(AuditPersistenceService auditPersistenceService) {
        this.auditPersistenceService = auditPersistenceService;
    }

    @GetMapping("/{dealId}")
    public List<VerificationAuditResponse> getAuditHistory(@PathVariable UUID dealId) {
        return auditPersistenceService.getAuditsByDealId(dealId);
    }
}
