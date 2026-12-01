package com.corpbank.document.dto;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import com.corpbank.document.domain.DocumentSlot;
import com.corpbank.document.domain.DossierStatus;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record DossierResponse(
        UUID dossierId,
        UUID dealId,
        UUID clientId,
        String innHash,
        EntityType entityType,
        ProductType productType,
        int verificationCycleId,
        DossierStatus dossierStatus,
        String managerTabNumber,
        DealStatus dealStatus,
        Map<String, Object> questionnaire,
        List<DocumentSlot> documents,
        Instant createdAt,
        Instant updatedAt,
        Long version
) {
}
