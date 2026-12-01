package com.corpbank.deal.service;

import com.corpbank.deal.domain.Deal;
import com.corpbank.deal.domain.DealStatusHistory;
import com.corpbank.deal.dto.DealResponse;
import com.corpbank.deal.dto.DealStatusHistoryResponse;

import java.util.List;

public final class DealMapper {

    private DealMapper() {
    }

    public static DealResponse toResponse(Deal deal, List<DealStatusHistory> historyRows) {
        List<DealStatusHistoryResponse> history = historyRows.stream()
                .map(h -> new DealStatusHistoryResponse(
                        h.getHistoryId(),
                        h.getFromStatus(),
                        h.getToStatus(),
                        h.getChangedBy(),
                        h.getChangedAt(),
                        h.getComment()))
                .toList();

        return new DealResponse(
                deal.getDealId(),
                deal.getClientId(),
                deal.getInnHash(),
                deal.getProductType(),
                deal.getRequestedAmount(),
                deal.getApprovedAmount(),
                deal.getCurrency(),
                deal.getTermMonths(),
                deal.getStatus(),
                deal.getVerificationCycleId(),
                deal.getRejectionReason(),
                deal.getManagerTabNumber(),
                deal.getAnalystTabNumber(),
                deal.getCreatedAt(),
                deal.getUpdatedAt(),
                deal.getVersion(),
                history
        );
    }
}
