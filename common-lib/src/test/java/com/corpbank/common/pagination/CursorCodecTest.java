package com.corpbank.common.pagination;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CursorCodecTest {

    @Test
    void shouldEncodeAndDecodeWithNanosecondPrecision() {
        Instant createdAt = Instant.parse("2026-12-01T15:42:11.123456789Z");
        UUID id = UUID.fromString("11111111-2222-3333-4444-555555555555");

        String token = CursorCodec.encode(createdAt, id);
        CursorToken decoded = CursorCodec.decode(token);

        assertThat(token).doesNotContain("=").doesNotContain("+").doesNotContain("/");
        assertThat(decoded.createdAt()).isEqualTo(createdAt);
        assertThat(decoded.id()).isEqualTo(id);
    }

    @Test
    void shouldRejectMalformedCursors() {
        assertThatThrownBy(() -> CursorCodec.decode(" "))
                .isInstanceOf(InvalidCursorException.class);
        assertThatThrownBy(() -> CursorCodec.decode("not-base64-!!!"))
                .isInstanceOf(InvalidCursorException.class);
        assertThatThrownBy(() -> CursorCodec.decode("MToy"))
                .isInstanceOf(InvalidCursorException.class);
    }
}
