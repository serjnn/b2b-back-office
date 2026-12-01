package com.corpbank.document.config;

import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Map;

@ConfigurationProperties(prefix = "corp.dossier")
public record DossierProperties(
        String cryptoproBaseUrl,
        String minioEndpoint,
        String minioAccessKey,
        String minioSecretKey,
        String minioBucket,
        Map<String, List<String>> checklists
) {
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
}
