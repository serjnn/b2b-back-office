package com.corpbank.document.config;

import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@ConfigurationProperties(prefix = "corp.dossier")
public record DossierProperties(
        String cryptoproBaseUrl,
        String minioEndpoint,
        String minioAccessKey,
        String minioSecretKey,
        String minioBucket,
        Map<String, List<String>> checklists
) {
    private static final Set<String> KNOWN_OPTIONAL_DOC_TYPES = Set.of(
            "POWER_OF_ATTORNEY",
            "ADDITIONAL_AGREEMENT",
            "FINANCIAL_STATEMENT",
            "TAX_CERTIFICATE",
            "GUARANTEE_LETTER",
            "CHARTER",
            "BALANCE_SHEET",
            "DIRECTOR_PASSPORT",
            "CONTRACT_COPY",
            "IE_PASSPORT",
            "EGRIP_EXTRACT",
            "TAX_DECLARATION"
    );

    public DossierProperties {
        checklists = checklists != null ? Map.copyOf(checklists) : Map.of();
    }

    public List<String> requiredDocTypes(EntityType entityType, ProductType productType) {
        String key = entityType.name() + ":" + productType.name();
        List<String> configured = checklists.get(key);
        if (configured != null && !configured.isEmpty()) {
            return List.copyOf(configured);
        }
        return entityType == EntityType.LEGAL_ENTITY
                ? List.of("CHARTER", "BALANCE_SHEET", "DIRECTOR_PASSPORT")
                : List.of("IE_PASSPORT", "EGRIP_EXTRACT", "TAX_DECLARATION");
    }

    public boolean isAllowedDocType(String normalizedDocType) {
        if (normalizedDocType == null || !normalizedDocType.matches("^[A-Z0-9_]{2,64}$")) {
            return false;
        }
        if (KNOWN_OPTIONAL_DOC_TYPES.contains(normalizedDocType)) {
            return true;
        }
        Set<String> configured = new HashSet<>();
        checklists.values().forEach(configured::addAll);
        return configured.contains(normalizedDocType);
    }
}
