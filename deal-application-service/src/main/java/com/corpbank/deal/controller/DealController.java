package com.corpbank.deal.controller;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.pagination.CursorPageResponse;
import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.deal.dto.DealCreateRequest;
import com.corpbank.deal.dto.DealResponse;
import com.corpbank.deal.dto.DealStatusUpdateRequest;
import com.corpbank.deal.service.DealService;
import com.corpbank.deal.service.DealService.DealCreateResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/deals")
@Validated
public class DealController {

    private final DealService dealService;

    public DealController(DealService dealService) {
        this.dealService = dealService;
    }

    @PostMapping
    public ResponseEntity<DealResponse> createDeal(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String idempotencyKey,
            @Valid @RequestBody DealCreateRequest request,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        DealCreateResult result = dealService.createDeal(request, idempotencyKey, principal);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(result.deal());
    }

    @GetMapping("/{dealId}")
    public DealResponse getDeal(
            @PathVariable UUID dealId,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return dealService.getDeal(dealId, principal);
    }

    @PatchMapping("/{dealId}/status")
    public DealResponse updateStatus(
            @PathVariable UUID dealId,
            @Valid @RequestBody DealStatusUpdateRequest request,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return dealService.updateStatus(dealId, request, principal);
    }

    @GetMapping
    public CursorPageResponse<DealResponse> listDeals(
            @RequestParam(required = false) DealStatus status,
            @RequestParam(required = false) ProductType productType,
            @RequestParam(required = false) String managerTabNumber,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return dealService.listDeals(status, productType, managerTabNumber, cursor, limit, principal);
    }
}
