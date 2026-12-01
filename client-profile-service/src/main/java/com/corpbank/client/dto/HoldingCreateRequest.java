package com.corpbank.client.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.UUID;

public record HoldingCreateRequest(
        @NotBlank String holdingName,
        UUID headCompanyId
) {
}
