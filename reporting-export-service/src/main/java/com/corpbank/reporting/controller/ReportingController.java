package com.corpbank.reporting.controller;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.reporting.dto.ExportAuditEntry;
import com.corpbank.reporting.dto.FunnelReportResponse;
import com.corpbank.reporting.service.ReportingService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/v1/reports")
public class ReportingController {

    private static final String XLSX_MEDIA_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final ReportingService reportingService;

    public ReportingController(ReportingService reportingService) {
        this.reportingService = reportingService;
    }

    @GetMapping("/deals/export")
    public void exportDeals(
            @RequestParam(required = false) DealStatus status,
            @RequestParam(required = false) ProductType productType,
            @RequestParam(required = false) String managerTabNumber,
            @AuthenticationPrincipal CorpBankPrincipal principal,
            HttpServletResponse response) throws IOException {

        String scopedManagerTab = resolveScopedManagerTab(principal, managerTabNumber);

        response.setContentType(XLSX_MEDIA_TYPE);
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"deals-report.xlsx\"");
        reportingService.exportDealsToExcel(
                status,
                productType,
                scopedManagerTab,
                principal.actorIdentifier(),
                principal.primaryRole(),
                response.getOutputStream()
        );
    }

    @GetMapping("/funnel")
    public FunnelReportResponse getFunnelAnalytics(
            @RequestParam(required = false) String managerTabNumber,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        String scopedManagerTab = resolveScopedManagerTab(principal, managerTabNumber);
        return reportingService.getFunnelAnalytics(scopedManagerTab);
    }

    @GetMapping("/audit")
    @PreAuthorize("hasAnyRole('ADMIN', 'AUDITOR')")
    public List<ExportAuditEntry> getRecentExportsAudit() {
        return reportingService.getRecentAuditEntries();
    }

    private String resolveScopedManagerTab(CorpBankPrincipal principal, String requestedManagerTab) {
        if (principal == null) {
            throw new AccessDeniedException("Authentication principal is required");
        }
        String normalizedRequested = requestedManagerTab != null && !requestedManagerTab.isBlank()
                ? requestedManagerTab.trim()
                : null;
        if (principal.isManager()) {
            if (principal.tabNumber() == null || principal.tabNumber().isBlank()) {
                throw new AccessDeniedException("Manager principal must carry a non-blank tabNumber");
            }
            if (normalizedRequested != null && !normalizedRequested.equals(principal.tabNumber())) {
                throw new AccessDeniedException("Managers can only query or export deals owned by their own tabNumber");
            }
            return principal.tabNumber();
        }
        return normalizedRequested;
    }
}
