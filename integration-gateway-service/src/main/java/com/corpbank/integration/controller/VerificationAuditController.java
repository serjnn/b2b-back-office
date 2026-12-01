package com.corpbank.integration.controller;

import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.integration.dto.DealLookupResponse;
import com.corpbank.integration.dto.VerificationAuditResponse;
import com.corpbank.integration.feign.DealApplicationFeignClient;
import com.corpbank.integration.service.AuditPersistenceService;
import feign.FeignException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
    private final DealApplicationFeignClient dealApplicationClient;

    public VerificationAuditController(
            AuditPersistenceService auditPersistenceService,
            DealApplicationFeignClient dealApplicationClient) {
        this.auditPersistenceService = auditPersistenceService;
        this.dealApplicationClient = dealApplicationClient;
    }

    @GetMapping("/{dealId}")
    public List<VerificationAuditResponse> getAuditHistory(
            @PathVariable UUID dealId,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        enforceAccess(dealId, principal);
        return auditPersistenceService.getAuditsByDealId(dealId);
    }

    private void enforceAccess(UUID dealId, CorpBankPrincipal principal) {
        if (principal == null) {
            throw new AccessDeniedException("Authentication principal is required");
        }
        if (!principal.isManager()) {
            return;
        }
        if (principal.tabNumber() == null || principal.tabNumber().isBlank()) {
            throw new AccessDeniedException("Manager tab number is required to inspect deal audits");
        }
        DealLookupResponse deal;
        try {
            deal = dealApplicationClient.getDealById(dealId, "ROLE_SYSTEM");
        } catch (FeignException.NotFound ex) {
            throw new DealAuditNotFoundException("Deal not found for verification audit: " + dealId);
        } catch (FeignException ex) {
            throw new UpstreamDealLookupException("Unable to verify deal ownership for dealId=" + dealId, ex);
        }
        if (deal.managerTabNumber() == null || !principal.tabNumber().equals(deal.managerTabNumber())) {
            throw new AccessDeniedException("IDOR blocked: verification audit belongs to another manager");
        }
    }

    public static class DealAuditNotFoundException extends RuntimeException {
        public DealAuditNotFoundException(String message) {
            super(message);
        }
    }

    public static class UpstreamDealLookupException extends RuntimeException {
        public UpstreamDealLookupException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
