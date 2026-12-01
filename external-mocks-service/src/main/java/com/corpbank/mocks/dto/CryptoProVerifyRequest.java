package com.corpbank.mocks.dto;

import jakarta.validation.constraints.NotBlank;

public record CryptoProVerifyRequest(
        @NotBlank String documentSha256,
        @NotBlank String signatureBase64,
        @NotBlank String signerInn
) {
}
