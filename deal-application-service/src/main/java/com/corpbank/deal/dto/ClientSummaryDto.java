package com.corpbank.deal.dto;

import com.corpbank.common.domain.EntityType;

import java.util.UUID;

public record ClientSummaryDto(
        UUID clientId,
        EntityType entityType,
        String inn,
        String activeManagerTabNumber
) {
}
