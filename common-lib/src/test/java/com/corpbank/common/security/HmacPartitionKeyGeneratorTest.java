package com.corpbank.common.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HmacPartitionKeyGeneratorTest {

    @Test
    void shouldGenerateDeterministicHexWithoutLeakingRawInn() {
        HmacPartitionKeyGenerator generator = new HmacPartitionKeyGenerator("corp-pepper-2026-secret");

        String key1 = generator.generate("7707083893");
        String key2 = generator.generate(" 7707083893 ");
        String keyOther = generator.generate("7707083999");

        assertThat(key1).hasSize(64).matches("[0-9a-f]{64}").doesNotContain("7707083893");
        assertThat(key1).isEqualTo(key2);
        assertThat(key1).isNotEqualTo(keyOther);
    }

    @Test
    void shouldRejectBlankInputs() {
        assertThatThrownBy(() -> new HmacPartitionKeyGenerator(" "))
                .isInstanceOf(IllegalArgumentException.class);

        HmacPartitionKeyGenerator generator = new HmacPartitionKeyGenerator("pepper");
        assertThatThrownBy(() -> generator.generate(""))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
