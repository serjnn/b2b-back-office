package com.corpbank.common.pagination;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Encodes and decodes opaque URL-safe Base64 keyset cursor tokens from (createdAt, id).
 * Preserves full nanosecond precision so keyset queries remain deterministic under high write concurrency.
 */
public final class CursorCodec {

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private CursorCodec() {
    }

    public static String encode(Instant createdAt, UUID id) {
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(id, "id must not be null");
        String raw = createdAt.getEpochSecond() + ":" + createdAt.getNano() + ":" + id;
        return ENCODER.encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static CursorToken decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            throw new InvalidCursorException("Cursor token must not be blank");
        }
        try {
            String decoded = new String(DECODER.decode(cursor), StandardCharsets.UTF_8);
            String[] parts = decoded.split(":", -1);
            if (parts.length != 3) {
                throw new InvalidCursorException("Malformed cursor structure");
            }
            long epochSecond = Long.parseLong(parts[0]);
            int nano = Integer.parseInt(parts[1]);
            if (nano < 0 || nano > 999_999_999) {
                throw new InvalidCursorException("Invalid nanosecond component in cursor");
            }
            UUID id = UUID.fromString(parts[2]);
            return new CursorToken(Instant.ofEpochSecond(epochSecond, nano), id);
        } catch (InvalidCursorException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw new InvalidCursorException("Invalid cursor token", ex);
        }
    }
}
