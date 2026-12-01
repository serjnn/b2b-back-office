package com.corpbank.client.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record HoldingCreateRequest(
        @NotBlank @Size(max = 255) String holdingName,
        UUID headCompanyId
) {
    public HoldingCreateRequest {
        holdingName = holdingName != null ? holdingName.trim() : null;
    }
}
