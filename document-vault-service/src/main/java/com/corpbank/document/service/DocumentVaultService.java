package com.corpbank.document.service;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.event.DealCreatedEvent;
import com.corpbank.common.event.DossierInvalidatedEvent;
import com.corpbank.common.event.DossierReadyEvent;
import com.corpbank.common.event.KafkaTopics;
import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.document.config.DossierProperties;
import com.corpbank.document.domain.DocumentSlot;
import com.corpbank.document.domain.DocumentVersion;
import com.corpbank.document.domain.DocumentVersionStatus;
import com.corpbank.document.domain.Dossier;
import com.corpbank.document.dto.CryptoProVerifyRequest;
import com.corpbank.document.dto.CryptoProVerifyResponse;
import com.corpbank.document.dto.DossierResponse;
import com.corpbank.document.feign.CryptoProFeignClient;
import com.corpbank.document.repository.DossierRepository;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class DocumentVaultService {

    private static final Logger log = LoggerFactory.getLogger(DocumentVaultService.class);

    private final DossierRepository dossierRepository;
    private final DossierProperties dossierProperties;
    private final MinioStorageService minioStorageService;
    private final CryptoProFeignClient cryptoProFeignClient;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    public DocumentVaultService(
            DossierRepository dossierRepository,
            DossierProperties dossierProperties,
            MinioStorageService minioStorageService,
            CryptoProFeignClient cryptoProFeignClient,
            KafkaTemplate<String, Object> kafkaTemplate) {
        this.dossierRepository = dossierRepository;
        this.dossierProperties = dossierProperties;
        this.minioStorageService = minioStorageService;
        this.cryptoProFeignClient = cryptoProFeignClient;
        this.kafkaTemplate = kafkaTemplate;
    }

    public DossierResponse initializeDossierIdempotently(DealCreatedEvent event) {
        return dossierRepository.findByDealId(event.dealId())
                .map(this::toResponse)
                .orElseGet(() -> createDossierSafe(event));
    }

    public DossierResponse getDossier(UUID dealId, CorpBankPrincipal principal) {
        Dossier dossier = dossierRepository.findByDealId(dealId)
                .orElseThrow(() -> new DossierNotFoundException("Dossier not found for dealId=" + dealId));
        enforceAccess(dossier, principal);
        return toResponse(dossier);
    }

    public DossierResponse updateQuestionnaire(
            UUID dealId,
            Map<String, Object> questionnaire,
            CorpBankPrincipal principal) {
        Dossier dossier = dossierRepository.findByDealId(dealId)
                .orElseThrow(() -> new DossierNotFoundException("Dossier not found for dealId=" + dealId));
        enforceAccess(dossier, principal);
        enforceMutableDeal(dossier);
        dossier.setQuestionnaire(questionnaire);
        return toResponse(dossierRepository.save(dossier));
    }

    public DossierResponse uploadDocument(
            UUID dealId,
            String docType,
            MultipartFile file,
            String signatureBase64,
            String signerInn,
            CorpBankPrincipal principal) {

        String normalizedDocType = normalizeAndValidateDocType(docType);
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded document file must not be empty");
        }
        byte[] content = readBytes(file);
        validatePdfMagicBytes(content);

        Dossier current = dossierRepository.findByDealId(dealId)
                .orElseThrow(() -> new DossierNotFoundException("Dossier not found for dealId=" + dealId));
        enforceAccess(current, principal);
        enforceMutableDeal(current);

        String sha256 = computeSha256(content);

        // External CryptoPro EDS check and MinIO S3 upload run outside any DB transaction.
        CryptoProVerifyResponse verifyResult = verifySignature(sha256, signatureBase64, signerInn);
        if (!verifyResult.valid()) {
            throw new InvalidDigitalSignatureException(
                    verifyResult.failureReason() != null ? verifyResult.failureReason() : "Invalid CryptoPro EDS signature");
        }

        int nextVersion = current.nextVersionNumber(normalizedDocType);
        String objectKey = minioStorageService.buildObjectKey(dealId, normalizedDocType, nextVersion);
        minioStorageService.upload(objectKey, content, file.getContentType());

        DocumentVersion version = new DocumentVersion(
                nextVersion,
                objectKey,
                sha256,
                file.getOriginalFilename() != null ? file.getOriginalFilename() : normalizedDocType + ".pdf",
                content.length,
                verifyResult.certificateThumbprint(),
                DocumentVersionStatus.VALIDATED,
                Instant.now(),
                null
        );

        DossierSavedOutcome outcome = saveUploadWithRetry(dealId, normalizedDocType, version, principal);
        Dossier saved = outcome.dossier();
        if (outcome.replacedWhileReady()) {
            // Re-issue invalidation + readiness at the bumped verificationCycleId so TOCTOU document
            // swaps cannot reuse a prior verification cycle's READY signal.
            DossierInvalidatedEvent invalidatedEvent = new DossierInvalidatedEvent(
                    UUID.randomUUID(),
                    saved.getDealId(),
                    saved.getInnHash(),
                    normalizedDocType,
                    outcome.effectiveCycleId(),
                    "Required document replaced while dossier READY",
                    Instant.now()
            );
            publishEvent(KafkaTopics.DOCUMENTS_EVENTS, saved.getInnHash(), invalidatedEvent);
            publishEvent(KafkaTopics.DOCUMENTS_EVENTS, saved.getInnHash(),
                    buildDossierReadyEvent(saved, outcome.effectiveCycleId()));
        } else if (outcome.becameReady()) {
            publishEvent(KafkaTopics.DOCUMENTS_EVENTS, saved.getInnHash(),
                    buildDossierReadyEvent(saved, saved.getVerificationCycleId()));
        }
        return toResponse(saved);
    }

    public DossierResponse revokeDocument(
            UUID dealId,
            String docType,
            String reason,
            CorpBankPrincipal principal) {
        String normalizedDocType = normalizeAndValidateDocType(docType);
        String effectiveReason = (reason != null && !reason.isBlank()) ? reason.trim() : "Document revoked by operator";

        Dossier dossier = dossierRepository.findByDealId(dealId)
                .orElseThrow(() -> new DossierNotFoundException("Dossier not found for dealId=" + dealId));
        enforceAccess(dossier, principal);
        enforceMutableDeal(dossier);

        // Audit rule: never delete binary objects from MinIO; mark version REVOKED in MongoDB only.
        int newCycleId = dossier.revokeDocument(normalizedDocType);
        Dossier saved = dossierRepository.save(dossier);

        DossierInvalidatedEvent invalidatedEvent = new DossierInvalidatedEvent(
                UUID.randomUUID(),
                saved.getDealId(),
                saved.getInnHash(),
                normalizedDocType,
                newCycleId,
                effectiveReason,
                Instant.now()
        );
        publishEvent(KafkaTopics.DOCUMENTS_EVENTS, saved.getInnHash(), invalidatedEvent);
        return toResponse(saved);
    }

    public byte[] downloadDocument(
            UUID dealId,
            String docType,
            Integer version,
            CorpBankPrincipal principal) {
        String normalizedDocType = normalizeAndValidateDocType(docType);
        Dossier dossier = dossierRepository.findByDealId(dealId)
                .orElseThrow(() -> new DossierNotFoundException("Dossier not found for dealId=" + dealId));
        enforceAccess(dossier, principal);

        DocumentSlot slot = dossier.getDocuments().stream()
                .filter(s -> s.docType().equals(normalizedDocType))
                .findFirst()
                .orElseThrow(() -> new DossierNotFoundException("Document type not found: " + normalizedDocType));
        if (slot.versions().isEmpty()) {
            throw new DossierNotFoundException("No versions uploaded for docType=" + normalizedDocType);
        }

        DocumentVersion target;
        if (version != null) {
            if (principal.isManager()) {
                throw new AccessDeniedException("Managers cannot download historical or revoked document versions");
            }
            target = slot.versions().stream()
                    .filter(v -> v.version() == version)
                    .findFirst()
                    .orElseThrow(() -> new DossierNotFoundException(
                            "Document version " + version + " not found for docType=" + normalizedDocType));
        } else {
            target = slot.versions().stream()
                    .filter(v -> v.status() == DocumentVersionStatus.VALIDATED)
                    .reduce((first, second) -> second)
                    .orElseThrow(() -> new IllegalStateException(
                            "No active validated document version available for download for docType=" + normalizedDocType));
        }
        return minioStorageService.download(target.objectKey());
    }

    public void syncDealStatus(UUID dealId, DealStatus nextStatus) {
        if (dealId == null || nextStatus == null) {
            return;
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            Dossier dossier = dossierRepository.findByDealId(dealId).orElse(null);
            if (dossier == null) {
                log.debug("Ignoring dealStatus sync because dossier does not exist yet for dealId={}", dealId);
                return;
            }
            if (nextStatus.equals(dossier.getDealStatus())) {
                return;
            }
            dossier.updateDealStatus(nextStatus);
            try {
                dossierRepository.save(dossier);
                return;
            } catch (OptimisticLockingFailureException ex) {
                log.debug("Retrying dealStatus sync after optimistic lock conflict attempt={}", attempt + 1);
            }
        }
        throw new OptimisticLockingFailureException("Concurrent dossier status sync conflict for dealId=" + dealId);
    }

    private DossierSavedOutcome saveUploadWithRetry(
            UUID dealId,
            String docType,
            DocumentVersion baseVersion,
            CorpBankPrincipal principal) {
        for (int attempt = 0; attempt < 3; attempt++) {
            Dossier dossier = dossierRepository.findByDealId(dealId)
                    .orElseThrow(() -> new DossierNotFoundException("Dossier not found for dealId=" + dealId));
            enforceAccess(dossier, principal);
            enforceMutableDeal(dossier);
            int adjustedVersionNumber = dossier.nextVersionNumber(docType);
            DocumentVersion versionToSave = adjustedVersionNumber == baseVersion.version()
                    ? baseVersion
                    : new DocumentVersion(
                            adjustedVersionNumber,
                            baseVersion.objectKey(),
                            baseVersion.sha256(),
                            baseVersion.originalFilename(),
                            baseVersion.sizeBytes(),
                            baseVersion.certificateThumbprint(),
                            baseVersion.status(),
                            baseVersion.uploadedAt(),
                            baseVersion.revokedAt()
                    );
            Dossier.DocumentRecordOutcome outcome = dossier.recordValidatedDocumentWithOutcome(docType, versionToSave);
            try {
                Dossier saved = dossierRepository.save(dossier);
                return new DossierSavedOutcome(saved, outcome.becameReady(), outcome.replacedWhileReady(), outcome.effectiveCycleId());
            } catch (OptimisticLockingFailureException ex) {
                log.debug("Retrying MongoDB dossier save after optimistic lock conflict attempt={}", attempt + 1);
            }
        }
        throw new OptimisticLockingFailureException("Concurrent document update conflict for dealId=" + dealId);
    }

    private DossierResponse createDossierSafe(DealCreatedEvent event) {
        List<String> required = dossierProperties.requiredDocTypes(event.entityType(), event.productType());
        Dossier dossier = new Dossier(
                event.dealId(),
                event.clientId(),
                event.innHash(),
                event.entityType(),
                event.productType(),
                event.verificationCycleId(),
                event.managerTabNumber(),
                DealStatus.DOCS_PENDING,
                required
        );
        try {
            return toResponse(dossierRepository.insert(dossier));
        } catch (DuplicateKeyException ex) {
            return dossierRepository.findByDealId(event.dealId())
                    .map(this::toResponse)
                    .orElseThrow(() -> ex);
        }
    }

    private void enforceAccess(Dossier dossier, CorpBankPrincipal principal) {
        if (principal == null) {
            throw new AccessDeniedException("Authentication principal is required");
        }
        if (principal.isManager()) {
            if (principal.tabNumber() == null
                    || principal.tabNumber().isBlank()
                    || dossier.getManagerTabNumber() == null
                    || !principal.tabNumber().equals(dossier.getManagerTabNumber())) {
                throw new AccessDeniedException("Manager cannot access dossier owned by another manager");
            }
        }
    }

    private void enforceMutableDeal(Dossier dossier) {
        if (dossier.getDealStatus() != null && dossier.getDealStatus().isTerminal()) {
            throw new IllegalStateException(
                    "Dossier modifications are locked because deal is in terminal status " + dossier.getDealStatus());
        }
    }

    private String normalizeAndValidateDocType(String docType) {
        if (docType == null || docType.isBlank()) {
            throw new IllegalArgumentException("Document type must not be blank");
        }
        String normalized = docType.trim().toUpperCase();
        if (!dossierProperties.isAllowedDocType(normalized)) {
            throw new IllegalArgumentException("Unsupported document type: " + normalized);
        }
        return normalized;
    }

    private void validatePdfMagicBytes(byte[] content) {
        if (content == null || content.length < 5
                || content[0] != '%' || content[1] != 'P' || content[2] != 'D'
                || content[3] != 'F' || content[4] != '-') {
            throw new IllegalArgumentException("Uploaded file must be a valid PDF document (%PDF- header required)");
        }
    }

    private DossierReadyEvent buildDossierReadyEvent(Dossier saved, int verificationCycleId) {
        return new DossierReadyEvent(
                UUID.randomUUID(),
                saved.getDealId(),
                saved.getClientId(),
                saved.getInnHash(),
                saved.getEntityType(),
                saved.getProductType(),
                verificationCycleId,
                Instant.now()
        );
    }

    private CryptoProVerifyResponse verifySignature(String sha256, String signatureBase64, String signerInn) {
        try {
            return cryptoProFeignClient.verify(new CryptoProVerifyRequest(sha256, signatureBase64, signerInn));
        } catch (FeignException ex) {
            throw new ExternalCryptoProException("CryptoPro EDS service unavailable", ex);
        }
    }

    private void publishEvent(String topic, String partitionKey, Object event) {
        try {
            kafkaTemplate.send(topic, partitionKey, event).get(5, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to publish Kafka event to topic=" + topic, ex);
        }
    }

    private byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new IllegalArgumentException("Unable to read uploaded file content", ex);
        }
    }

    private String computeSha256(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private DossierResponse toResponse(Dossier d) {
        return new DossierResponse(
                d.getDossierId(),
                d.getDealId(),
                d.getClientId(),
                d.getInnHash(),
                d.getEntityType(),
                d.getProductType(),
                d.getVerificationCycleId(),
                d.getDossierStatus(),
                d.getManagerTabNumber(),
                d.getDealStatus(),
                d.getQuestionnaire(),
                d.getDocuments(),
                d.getCreatedAt(),
                d.getUpdatedAt(),
                d.getVersion()
        );
    }

    private record DossierSavedOutcome(
            Dossier dossier,
            boolean becameReady,
            boolean replacedWhileReady,
            int effectiveCycleId
    ) {
    }

    public static class DossierNotFoundException extends RuntimeException {
        public DossierNotFoundException(String message) {
            super(message);
        }
    }

    public static class InvalidDigitalSignatureException extends RuntimeException {
        public InvalidDigitalSignatureException(String message) {
            super(message);
        }
    }

    public static class ExternalCryptoProException extends RuntimeException {
        public ExternalCryptoProException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
