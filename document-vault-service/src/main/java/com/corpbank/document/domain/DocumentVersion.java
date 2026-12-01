package com.corpbank.document.domain;

import java.time.Instant;

public record DocumentVersion(
        int version,
        String objectKey,
        String sha256,
        String originalFilename,
        long sizeBytes,
        String certificateThumbprint,
        DocumentVersionStatus status,
        Instant uploadedAt,
        Instant revokedAt
) {
    public DocumentVersion withStatus(DocumentVersionStatus newStatus, Instant revokedTimestamp) {
        return new DocumentVersion(
                version,
                objectKey,
                sha256,
                originalFilename,
                sizeBytes,
                certificateThumbprint,
                newStatus,
                uploadedAt,
                revokedTimestamp != null ? revokedTimestamp : revokedAt
        );
    }
}
