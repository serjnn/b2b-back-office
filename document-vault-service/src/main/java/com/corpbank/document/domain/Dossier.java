package com.corpbank.document.domain;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.domain.ProductType;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Document(collection = "dossiers")
public class Dossier {

    @Id
    private UUID dossierId;

    @Indexed(unique = true)
    private UUID dealId;

    private UUID clientId;
    private String innHash;
    private EntityType entityType;
    private ProductType productType;
    private int verificationCycleId;
    private DossierStatus dossierStatus;
    private String managerTabNumber;
    private DealStatus dealStatus;
    private Map<String, Object> questionnaire = new LinkedHashMap<>();
    private List<DocumentSlot> documents = new ArrayList<>();
    private Instant createdAt;
    private Instant updatedAt;

    @Version
    private Long version;

    protected Dossier() {
    }

    public Dossier(
            UUID dealId,
            UUID clientId,
            String innHash,
            EntityType entityType,
            ProductType productType,
            int verificationCycleId,
            List<String> requiredDocTypes) {
        this(dealId, clientId, innHash, entityType, productType, verificationCycleId, null, DealStatus.DOCS_PENDING, requiredDocTypes);
    }

    public Dossier(
            UUID dealId,
            UUID clientId,
            String innHash,
            EntityType entityType,
            ProductType productType,
            int verificationCycleId,
            String managerTabNumber,
            DealStatus dealStatus,
            List<String> requiredDocTypes) {
        Instant now = Instant.now();
        this.dossierId = UUID.randomUUID();
        this.dealId = dealId;
        this.clientId = clientId;
        this.innHash = innHash;
        this.entityType = entityType;
        this.productType = productType;
        this.verificationCycleId = verificationCycleId;
        this.dossierStatus = DossierStatus.INCOMPLETE;
        this.managerTabNumber = managerTabNumber;
        this.dealStatus = dealStatus != null ? dealStatus : DealStatus.DOCS_PENDING;
        this.createdAt = now;
        this.updatedAt = now;
        this.documents = new ArrayList<>();
        for (String docType : requiredDocTypes) {
            this.documents.add(new DocumentSlot(docType, true, DocumentSlotStatus.MISSING, List.of()));
        }
    }

    public int nextVersionNumber(String docType) {
        return documents.stream()
                .filter(slot -> slot.docType().equals(docType))
                .findFirst()
                .map(slot -> slot.versions().size() + 1)
                .orElse(1);
    }

    public boolean recordValidatedDocument(String docType, DocumentVersion newVersion) {
        return recordValidatedDocumentWithOutcome(docType, newVersion).becameReady();
    }

    /**
     * Records a cryptographically validated document version.
     *
     * <p>TOCTOU Swap Guard: replacing a required document while the dossier is already {@code READY}
     * bumps {@code verificationCycleId} and flags {@code replacedWhileReady=true} so downstream
     * verification and deal state machines re-run checks against the updated document version.
     */
    public DocumentRecordOutcome recordValidatedDocumentWithOutcome(String docType, DocumentVersion newVersion) {
        List<DocumentSlot> updatedSlots = new ArrayList<>();
        boolean found = false;
        boolean targetSlotRequired = false;
        for (DocumentSlot slot : documents) {
            if (slot.docType().equals(docType)) {
                targetSlotRequired = slot.required();
                List<DocumentVersion> nextVersions = new ArrayList<>();
                for (DocumentVersion existing : slot.versions()) {
                    if (existing.status() == DocumentVersionStatus.VALIDATED) {
                        nextVersions.add(existing.withStatus(DocumentVersionStatus.SUPERSEDED, null));
                    } else {
                        nextVersions.add(existing);
                    }
                }
                nextVersions.add(newVersion);
                updatedSlots.add(new DocumentSlot(docType, slot.required(), DocumentSlotStatus.VALIDATED, nextVersions));
                found = true;
            } else {
                updatedSlots.add(slot);
            }
        }
        if (!found) {
            updatedSlots.add(new DocumentSlot(docType, false, DocumentSlotStatus.VALIDATED, List.of(newVersion)));
        }
        this.documents = updatedSlots;
        this.updatedAt = Instant.now();

        DossierStatus previousStatus = this.dossierStatus;
        boolean allRequiredValidated = this.documents.stream()
                .filter(DocumentSlot::required)
                .allMatch(slot -> slot.currentStatus() == DocumentSlotStatus.VALIDATED);
        this.dossierStatus = allRequiredValidated ? DossierStatus.READY : DossierStatus.INCOMPLETE;

        boolean replacedWhileReady = previousStatus == DossierStatus.READY && targetSlotRequired && allRequiredValidated;
        if (replacedWhileReady) {
            this.verificationCycleId = this.verificationCycleId + 1;
        }
        boolean becameReady = previousStatus != DossierStatus.READY && allRequiredValidated;
        return new DocumentRecordOutcome(becameReady, replacedWhileReady, this.verificationCycleId);
    }

    public int revokeDocument(String docType) {
        Instant now = Instant.now();
        List<DocumentSlot> updatedSlots = new ArrayList<>();
        boolean found = false;
        for (DocumentSlot slot : documents) {
            if (slot.docType().equals(docType)) {
                if (slot.versions().isEmpty()) {
                    throw new IllegalStateException("No uploaded document versions to revoke for docType=" + docType);
                }
                boolean hasValidated = slot.versions().stream()
                        .anyMatch(v -> v.status() == DocumentVersionStatus.VALIDATED);
                if (!hasValidated) {
                    throw new IllegalStateException("No active validated document version to revoke for docType=" + docType);
                }
                List<DocumentVersion> nextVersions = new ArrayList<>();
                for (DocumentVersion v : slot.versions()) {
                    if (v.status() == DocumentVersionStatus.VALIDATED) {
                        nextVersions.add(v.withStatus(DocumentVersionStatus.REVOKED, now));
                    } else {
                        nextVersions.add(v);
                    }
                }
                updatedSlots.add(new DocumentSlot(docType, slot.required(), DocumentSlotStatus.REVOKED, nextVersions));
                found = true;
            } else {
                updatedSlots.add(slot);
            }
        }
        if (!found) {
            throw new IllegalArgumentException("Document type not found in dossier: " + docType);
        }
        this.documents = updatedSlots;
        this.dossierStatus = DossierStatus.INCOMPLETE;
        this.verificationCycleId = this.verificationCycleId + 1;
        this.updatedAt = now;
        return this.verificationCycleId;
    }

    public void updateDealStatus(DealStatus nextStatus) {
        if (nextStatus != null) {
            this.dealStatus = nextStatus;
            this.updatedAt = Instant.now();
        }
    }

    public UUID getDossierId() {
        return dossierId;
    }

    public UUID getDealId() {
        return dealId;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getInnHash() {
        return innHash;
    }

    public EntityType getEntityType() {
        return entityType;
    }

    public ProductType getProductType() {
        return productType;
    }

    public int getVerificationCycleId() {
        return verificationCycleId;
    }

    public DossierStatus getDossierStatus() {
        return dossierStatus;
    }

    public String getManagerTabNumber() {
        return managerTabNumber;
    }

    public DealStatus getDealStatus() {
        return dealStatus;
    }

    public Map<String, Object> getQuestionnaire() {
        return questionnaire;
    }

    public void setQuestionnaire(Map<String, Object> questionnaire) {
        this.questionnaire = questionnaire != null ? new LinkedHashMap<>(questionnaire) : new LinkedHashMap<>();
        this.updatedAt = Instant.now();
    }

    public List<DocumentSlot> getDocuments() {
        return documents;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getVersion() {
        return version;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Dossier other)) {
            return false;
        }
        return dossierId != null && Objects.equals(dossierId, other.dossierId);
    }

    @Override
    public int hashCode() {
        return Dossier.class.hashCode();
    }

    public record DocumentRecordOutcome(
            boolean becameReady,
            boolean replacedWhileReady,
            int effectiveCycleId
    ) {
    }
}
