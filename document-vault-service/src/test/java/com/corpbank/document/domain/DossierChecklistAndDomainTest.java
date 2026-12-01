package com.corpbank.document.domain;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import com.corpbank.document.config.DossierProperties;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DossierChecklistAndDomainTest {

    @Test
    void shouldResolveChecklistRulesForLegalEntityAndIndividualEntrepreneur() {
        DossierProperties props = new DossierProperties(
                "http://localhost:8085",
                "http://localhost:9000",
                "access",
                "secret",
                "corp-dossiers",
                Map.of(
                        "LEGAL_ENTITY:CREDIT_LINE", List.of("CHARTER", "BALANCE_SHEET", "DIRECTOR_PASSPORT"),
                        "IE:CREDIT_LINE", List.of("IE_PASSPORT", "EGRIP_EXTRACT", "TAX_DECLARATION"),
                        "IE:RKO", List.of("IE_PASSPORT", "EGRIP_EXTRACT")
                )
        );

        assertThat(props.requiredDocTypes(EntityType.LEGAL_ENTITY, ProductType.CREDIT_LINE))
                .containsExactly("CHARTER", "BALANCE_SHEET", "DIRECTOR_PASSPORT");
        assertThat(props.requiredDocTypes(EntityType.IE, ProductType.CREDIT_LINE))
                .containsExactly("IE_PASSPORT", "EGRIP_EXTRACT", "TAX_DECLARATION");
        assertThat(props.requiredDocTypes(EntityType.IE, ProductType.RKO))
                .containsExactly("IE_PASSPORT", "EGRIP_EXTRACT");
        assertThat(props.requiredDocTypes(EntityType.LEGAL_ENTITY, ProductType.OVERDRAFT))
                .containsExactly("CHARTER", "BALANCE_SHEET", "DIRECTOR_PASSPORT");
    }

    @Test
    void shouldTransitionToReadyRevokeAndSupersedeVersionsProperly() {
        UUID dealId = UUID.randomUUID();
        Dossier dossier = new Dossier(
                dealId,
                UUID.randomUUID(),
                "hash-inn",
                EntityType.IE,
                ProductType.RKO,
                1,
                List.of("IE_PASSPORT", "EGRIP_EXTRACT")
        );

        assertThat(dossier.getDossierStatus()).isEqualTo(DossierStatus.INCOMPLETE);
        assertThat(dossier.nextVersionNumber("IE_PASSPORT")).isEqualTo(1);

        boolean ready1 = dossier.recordValidatedDocument("IE_PASSPORT",
                version(1, "2026/12/" + dealId + "/IE_PASSPORT_v1.pdf", "sha1"));
        assertThat(ready1).isFalse();
        assertThat(dossier.getDossierStatus()).isEqualTo(DossierStatus.INCOMPLETE);

        boolean ready2 = dossier.recordValidatedDocument("EGRIP_EXTRACT",
                version(1, "2026/12/" + dealId + "/EGRIP_EXTRACT_v1.pdf", "sha2"));
        assertThat(ready2).isTrue();
        assertThat(dossier.getDossierStatus()).isEqualTo(DossierStatus.READY);

        // Uploading an optional doc after READY should keep READY without re-firing readiness transition
        boolean readyOptional = dossier.recordValidatedDocument("POWER_OF_ATTORNEY",
                version(1, "2026/12/" + dealId + "/POWER_OF_ATTORNEY_v1.pdf", "sha3"));
        assertThat(readyOptional).isFalse();
        assertThat(dossier.getDossierStatus()).isEqualTo(DossierStatus.READY);

        int newCycleId = dossier.revokeDocument("IE_PASSPORT");
        assertThat(newCycleId).isEqualTo(2);
        assertThat(dossier.getVerificationCycleId()).isEqualTo(2);
        assertThat(dossier.getDossierStatus()).isEqualTo(DossierStatus.INCOMPLETE);
        assertThat(dossier.getDocuments().get(0).currentStatus()).isEqualTo(DocumentSlotStatus.REVOKED);
        assertThat(dossier.getDocuments().get(0).versions().get(0).status()).isEqualTo(DocumentVersionStatus.REVOKED);

        assertThatThrownBy(() -> dossier.revokeDocument("IE_PASSPORT"))
                .isInstanceOf(IllegalStateException.class);

        assertThat(dossier.nextVersionNumber("IE_PASSPORT")).isEqualTo(2);
        boolean reReady = dossier.recordValidatedDocument("IE_PASSPORT",
                version(2, "2026/12/" + dealId + "/IE_PASSPORT_v2.pdf", "sha4"));
        assertThat(reReady).isTrue();
        assertThat(dossier.getDossierStatus()).isEqualTo(DossierStatus.READY);
        assertThat(dossier.getDocuments().get(0).versions()).hasSize(2);
        assertThat(dossier.getDocuments().get(0).versions().get(0).status()).isEqualTo(DocumentVersionStatus.REVOKED);
        assertThat(dossier.getDocuments().get(0).versions().get(1).status()).isEqualTo(DocumentVersionStatus.VALIDATED);

        // Replacing a required doc while ALREADY READY bumps cycleId and flags replacedWhileReady
        Dossier.DocumentRecordOutcome swapOutcome = dossier.recordValidatedDocumentWithOutcome("IE_PASSPORT",
                version(3, "2026/12/" + dealId + "/IE_PASSPORT_v3.pdf", "sha5"));
        assertThat(swapOutcome.becameReady()).isFalse();
        assertThat(swapOutcome.replacedWhileReady()).isTrue();
        assertThat(swapOutcome.effectiveCycleId()).isEqualTo(3);
        assertThat(dossier.getVerificationCycleId()).isEqualTo(3);
        assertThat(dossier.getDocuments().get(0).versions().get(1).status()).isEqualTo(DocumentVersionStatus.SUPERSEDED);
        assertThat(dossier.getDocuments().get(0).versions().get(2).status()).isEqualTo(DocumentVersionStatus.VALIDATED);

        dossier.updateDealStatus(DealStatus.CLOSED_WON);
        assertThat(dossier.getDealStatus()).isEqualTo(DealStatus.CLOSED_WON);
    }

    private DocumentVersion version(int v, String key, String sha) {
        return new DocumentVersion(
                v,
                key,
                sha,
                "doc.pdf",
                128L,
                "THUMB-" + v,
                DocumentVersionStatus.VALIDATED,
                Instant.now(),
                null
        );
    }
}
