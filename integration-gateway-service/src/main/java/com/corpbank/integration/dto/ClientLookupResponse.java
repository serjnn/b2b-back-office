package com.corpbank.integration.dto;

import com.corpbank.common.domain.EntityType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ClientLookupResponse(
        UUID clientId,
        EntityType entityType,
        String inn
) {
}
