package com.corpbank.common.api;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ApiErrorResponseTest {

    @Test
    void shouldPopulateDefaultsAndImmutableViolations() {
        ApiErrorResponse error = ApiErrorResponse.validation(
                "Invalid request payload",
                "/api/v1/clients",
                List.of(new ApiErrorResponse.FieldViolation("inn", "must match 10 or 12 digits"))
        );

        assertThat(error.status()).isEqualTo(400);
        assertThat(error.title()).isEqualTo("Validation Failed");
        assertThat(error.timestamp()).isNotNull();
        assertThat(error.errors()).hasSize(1);
        assertThat(error.errors().get(0).field()).isEqualTo("inn");
    }
}
