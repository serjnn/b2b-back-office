package com.corpbank.common.security;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Generates deterministic HMAC-SHA256 partition keys from a corporate client's INN.
 *
 * <p>Fintech safeguard (152-FZ / Banking Secrecy): Raw taxpayer IDs (INN) must never be used
 * directly as Kafka record keys because Kafka broker logs, topic inspection tools, and DLT
 * monitors expose keys in plaintext. HMAC-SHA256 preserves strict per-client ordering across
 * partitions without leaking PII.
 */
public final class HmacPartitionKeyGenerator {

    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec signingKey;

    public HmacPartitionKeyGenerator(String secretPepper) {
        if (secretPepper == null || secretPepper.isBlank()) {
            throw new IllegalArgumentException("HMAC secret pepper must not be blank");
        }
        this.signingKey = new SecretKeySpec(secretPepper.getBytes(StandardCharsets.UTF_8), ALGORITHM);
    }

    /**
     * Computes lowercase hex HMAC-SHA256 of the supplied INN.
     * A fresh {@link Mac} instance is initialized per call because {@code javax.crypto.Mac} is not thread-safe.
     */
    public String generate(String inn) {
        if (inn == null || inn.isBlank()) {
            throw new IllegalArgumentException("INN must not be blank");
        }
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(signingKey);
            byte[] digest = mac.doFinal(inn.trim().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | InvalidKeyException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 partition key", ex);
        }
    }
}
