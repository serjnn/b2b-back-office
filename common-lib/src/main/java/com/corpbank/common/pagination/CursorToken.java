package com.corpbank.common.pagination;

import java.time.Instant;
import java.util.UUID;

/**
 * Decoded keyset token representing the deterministic ordering tuple (createdAt, id).
 */
public record CursorToken(Instant createdAt, UUID id) {
}
