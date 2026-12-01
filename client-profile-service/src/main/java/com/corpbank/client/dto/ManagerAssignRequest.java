package com.corpbank.client.dto;

import jakarta.validation.constraints.NotBlank;

public record ManagerAssignRequest(
        @NotBlank String managerTabNumber,
        @NotBlank String departmentCode
) {
}
