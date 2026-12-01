package com.corpbank.mocks.controller;

import com.corpbank.mocks.dto.CryptoProVerifyRequest;
import com.corpbank.mocks.dto.CryptoProVerifyResponse;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Base64;

@RestController
@RequestMapping("/mock/cryptopro")
public class CryptoProMockController {

    private static final Logger log = LoggerFactory.getLogger(CryptoProMockController.class);

    @PostMapping("/verify")
    public CryptoProVerifyResponse verify(@Valid @RequestBody CryptoProVerifyRequest request) {
        log.info("CryptoPro EDS verification requested for signer inn={}", request.signerInn());
        String sig = request.signatureBase64().trim();

        if ("INVALID".equalsIgnoreCase(sig) || sig.toUpperCase().startsWith("BAD_")) {
            return new CryptoProVerifyResponse(
                    false,
                    null,
                    "INN=" + request.signerInn(),
                    Instant.now(),
                    "Detached CMS signature failed cryptographic check"
            );
        }

        if (sig.startsWith("SIG:")) {
            boolean matchesHash = sig.equals("SIG:" + request.documentSha256());
            return new CryptoProVerifyResponse(
                    matchesHash,
                    matchesHash ? "SHA1-THUMB-" + request.documentSha256().substring(0, Math.min(8, request.documentSha256().length())) : null,
                    "CN=CorpSigner, INN=" + request.signerInn(),
                    Instant.now(),
                    matchesHash ? null : "Signature hash mismatch against document SHA-256"
            );
        }

        try {
            Base64.getDecoder().decode(sig);
        } catch (IllegalArgumentException ex) {
            return new CryptoProVerifyResponse(
                    false,
                    null,
                    "INN=" + request.signerInn(),
                    Instant.now(),
                    "Malformed Base64 detached signature"
            );
        }

        String thumb = "CP-" + request.documentSha256().substring(0, Math.min(12, request.documentSha256().length())).toUpperCase();
        return new CryptoProVerifyResponse(
                true,
                thumb,
                "CN=CorpSigner, INN=" + request.signerInn(),
                Instant.now(),
                null
        );
    }
}
