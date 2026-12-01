package com.corpbank.document.controller;

import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.common.validation.ValidInn;
import com.corpbank.document.dto.DossierResponse;
import com.corpbank.document.dto.QuestionnaireUpdateRequest;
import com.corpbank.document.service.DocumentVaultService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/dossiers")
@Validated
public class DossierController {

    private final DocumentVaultService vaultService;

    public DossierController(DocumentVaultService vaultService) {
        this.vaultService = vaultService;
    }

    @GetMapping("/{dealId}")
    public DossierResponse getDossier(
            @PathVariable UUID dealId,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return vaultService.getDossier(dealId, principal);
    }

    @PutMapping("/{dealId}/questionnaire")
    public DossierResponse updateQuestionnaire(
            @PathVariable UUID dealId,
            @Valid @RequestBody QuestionnaireUpdateRequest request,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return vaultService.updateQuestionnaire(dealId, request.questionnaire(), principal);
    }

    @PostMapping(path = "/{dealId}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public DossierResponse uploadDocument(
            @PathVariable UUID dealId,
            @RequestParam("docType")
            @NotBlank
            @Pattern(regexp = "^[A-Za-z0-9_]{2,64}$", message = "docType must be 2..64 alphanumeric/underscore characters")
            String docType,
            @RequestParam("file") MultipartFile file,
            @RequestParam("signatureBase64") @NotBlank String signatureBase64,
            @RequestParam("signerInn")
            @NotBlank
            @ValidInn
            String signerInn,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return vaultService.uploadDocument(dealId, docType, file, signatureBase64, signerInn, principal);
    }

    @DeleteMapping("/{dealId}/documents/{docType}")
    @PreAuthorize("hasAnyRole('ANALYST', 'UNDERWRITER', 'ADMIN')")
    public DossierResponse revokeDocument(
            @PathVariable UUID dealId,
            @PathVariable
            @NotBlank
            @Pattern(regexp = "^[A-Za-z0-9_]{2,64}$", message = "docType must be 2..64 alphanumeric/underscore characters")
            String docType,
            @RequestParam(value = "reason", required = false) String reason,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        return vaultService.revokeDocument(dealId, docType, reason, principal);
    }

    @GetMapping("/{dealId}/documents/{docType}")
    public ResponseEntity<byte[]> downloadLatestDocument(
            @PathVariable UUID dealId,
            @PathVariable
            @NotBlank
            @Pattern(regexp = "^[A-Za-z0-9_]{2,64}$", message = "docType must be 2..64 alphanumeric/underscore characters")
            String docType,
            @RequestParam(value = "version", required = false) Integer version,
            @AuthenticationPrincipal CorpBankPrincipal principal) {
        byte[] bytes = vaultService.downloadDocument(dealId, docType, version, principal);
        String safeDocType = docType.trim().toUpperCase().replaceAll("[^A-Z0-9_]", "");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(safeDocType + ".pdf")
                .build());
        return new ResponseEntity<>(bytes, headers, HttpStatus.OK);
    }
}
