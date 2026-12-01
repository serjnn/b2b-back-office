package com.corpbank.integration.dto;

import com.corpbank.common.domain.CheckStatus;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record FnsCheckResponse(
        String inn,
        CheckStatus status,
        boolean active,
        boolean hasTaxArrears,
        boolean accountFrozen,
        String details
) {
}
