package com.corpbank.common.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Shared JWT decoding/minting utilities for internal SSO verification, S2S service tokens, and security tests.
 */
public final class CorpBankJwtSupport {

    private static final int MIN_HS256_SECRET_BYTES = 32;

    private CorpBankJwtSupport() {
    }

    public static JwtDecoder createHmacJwtDecoder(String secret) {
        SecretKey key = toHmacKey(secret);
        return NimbusJwtDecoder.withSecretKey(key)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    public static JwtEncoder createHmacJwtEncoder(String secret) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(toHmacKey(secret)));
    }

    public static String mintToken(
            String secret,
            String issuer,
            CorpBankPrincipal principal,
            Duration ttl) {
        JwtEncoder encoder = createHmacJwtEncoder(secret);
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .id(UUID.randomUUID().toString())
                .issuer(issuer != null && !issuer.isBlank() ? issuer : "corpbank-sso")
                .issuedAt(now)
                .expiresAt(now.plus(ttl != null ? ttl : Duration.ofMinutes(10)))
                .subject(principal.subject() != null ? principal.subject() : principal.actorIdentifier())
                .claim("roles", List.copyOf(principal.roles()))
                .claim("service_account", principal.serviceAccount());

        if (principal.tabNumber() != null) {
            claims.claim("tab_number", principal.tabNumber());
        }
        if (principal.departmentCode() != null) {
            claims.claim("department_code", principal.departmentCode());
        }

        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    private static SecretKey toHmacKey(String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("JWT HMAC secret must not be blank");
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_HS256_SECRET_BYTES) {
            throw new IllegalArgumentException("JWT HMAC secret must be at least 32 bytes for HS256");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }
}
