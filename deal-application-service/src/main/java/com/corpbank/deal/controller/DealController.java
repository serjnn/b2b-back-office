package com.corpbank.deal.controller;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.pagination.CursorPageResponse;
import com.corpbank.deal.dto.DealCreateRequest;
import com.corpbank.deal.dto.DealResponse;
import com.corpbank.deal.dto.DealStatusUpdateRequest;
import com.corpbank.deal.security.UserPrincipal;
import com.corpbank.deal.service.DealService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/deals")
public class DealController {

    private final DealService dealService;

    public DealController(DealService dealService) {
        this.dealService = dealService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DealResponse createDeal(
            @Valid @RequestBody DealCreateRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return dealService.createDeal(request, principal);
    }

    @GetMapping("/{dealId}")
    public DealResponse getDeal(
            @PathVariable UUID dealId,
            @AuthenticationPrincipal UserPrincipal principal) {
        return dealService.getDeal(dealId, principal);
    }

    @PatchMapping("/{dealId}/status")
    public DealResponse updateStatus(
            @PathVariable UUID dealId,
            @Valid @RequestBody DealStatusUpdateRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return dealService.updateStatus(dealId, request, principal);
    }

    @GetMapping
    public CursorPageResponse<DealResponse> listDeals(
            @RequestParam(required = false) DealStatus status,
            @RequestParam(required = false) ProductType productType,
            @RequestParam(required = false) String managerTabNumber,
            @RequestParam(required = false) String cursor,
            @RequestParam(defaultValue = "20") int limit,
            @AuthenticationPrincipal UserPrincipal principal) {
        return dealService.listDeals(status, productType, managerTabNumber, cursor, limit, principal);
    }
}
