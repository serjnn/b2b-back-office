package com.corpbank.document.controller;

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
    public DossierResponse getDossier(@PathVariable UUID dealId) {
        return vaultService.getDossier(dealId);
    }

    @PutMapping("/{dealId}/questionnaire")
    public DossierResponse updateQuestionnaire(
            @PathVariable UUID dealId,
            @Valid @RequestBody QuestionnaireUpdateRequest request) {
        return vaultService.updateQuestionnaire(dealId, request.questionnaire());
    }

    @PostMapping(path = "/{dealId}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public DossierResponse uploadDocument(
            @PathVariable UUID dealId,
            @RequestParam("docType") @NotBlank String docType,
            @RequestParam("file") MultipartFile file,
            @RequestParam("signatureBase64") @NotBlank String signatureBase64,
            @RequestParam("signerInn")
            @NotBlank
            @Pattern(regexp = "^(\\d{10}|\\d{12})$", message = "signerInn must be 10 or 12 digits")
            String signerInn) {
        return vaultService.uploadDocument(dealId, docType, file, signatureBase64, signerInn);
    }

    @DeleteMapping("/{dealId}/documents/{docType}")
    public DossierResponse revokeDocument(
            @PathVariable UUID dealId,
            @PathVariable @NotBlank String docType,
            @RequestParam(value = "reason", required = false) String reason) {
        return vaultService.revokeDocument(dealId, docType, reason);
    }

    @GetMapping("/{dealId}/documents/{docType}")
    public ResponseEntity<byte[]> downloadLatestDocument(
            @PathVariable UUID dealId,
            @PathVariable @NotBlank String docType) {
        byte[] bytes = vaultService.downloadLatestDocument(dealId, docType);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(docType.trim().toUpperCase() + ".pdf")
                .build());
        return new ResponseEntity<>(bytes, headers, HttpStatus.OK);
    }
}
