package com.corpbank.client.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ManagerAssignRequest(
        @NotBlank @Size(max = 64) String managerTabNumber,
        @NotBlank @Size(max = 64) String departmentCode
) {
    public ManagerAssignRequest {
        managerTabNumber = managerTabNumber != null ? managerTabNumber.trim() : null;
        departmentCode = departmentCode != null ? departmentCode.trim() : null;
    }
}
