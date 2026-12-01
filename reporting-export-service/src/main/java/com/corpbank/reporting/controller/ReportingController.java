package com.corpbank.reporting.controller;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.ProductType;
import com.corpbank.reporting.dto.ExportAuditEntry;
import com.corpbank.reporting.dto.FunnelReportResponse;
import com.corpbank.reporting.service.ReportingService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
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
            Authentication authentication,
            HttpServletResponse response) throws IOException {

        String actor = authentication != null ? String.valueOf(authentication.getPrincipal()) : "UNKNOWN";
        String role = authentication != null
                ? authentication.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .findFirst()
                        .orElse("UNKNOWN")
                : "UNKNOWN";

        response.setContentType(XLSX_MEDIA_TYPE);
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"deals-report.xlsx\"");
        reportingService.exportDealsToExcel(
                status,
                productType,
                managerTabNumber,
                actor,
                role,
                response.getOutputStream()
        );
    }

    @GetMapping("/funnel")
    public FunnelReportResponse getFunnelAnalytics() {
        return reportingService.getFunnelAnalytics();
    }

    @GetMapping("/audit")
    public List<ExportAuditEntry> getRecentExportsAudit() {
        return reportingService.getRecentAuditEntries();
    }
}
