package com.corpbank.document.dto;

public record CryptoProVerifyRequest(
        String documentSha256,
        String signatureBase64,
        String signerInn
) {
}
