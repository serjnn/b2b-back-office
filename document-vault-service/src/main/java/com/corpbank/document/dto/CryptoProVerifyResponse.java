package com.corpbank.document.dto;

import java.time.Instant;

public record CryptoProVerifyResponse(
        boolean valid,
        String certificateThumbprint,
        String signerSubject,
        Instant verifiedAt,
        String failureReason
) {
}
