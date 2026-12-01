package com.corpbank.document.domain;

import java.util.List;

public record DocumentSlot(
        String docType,
        boolean required,
        DocumentSlotStatus currentStatus,
        List<DocumentVersion> versions
) {
    public DocumentSlot {
        versions = versions != null ? List.copyOf(versions) : List.of();
    }
}
