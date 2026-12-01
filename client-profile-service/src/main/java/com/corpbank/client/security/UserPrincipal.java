package com.corpbank.client.security;

public record UserPrincipal(
        String role,
        String tabNumber
) {
    public boolean isManager() {
        return "ROLE_MANAGER".equals(role);
    }
}
