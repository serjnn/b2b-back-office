package com.corpbank.document.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.Map;

public record QuestionnaireUpdateRequest(
        @NotEmpty Map<String, Object> questionnaire
) {
}
