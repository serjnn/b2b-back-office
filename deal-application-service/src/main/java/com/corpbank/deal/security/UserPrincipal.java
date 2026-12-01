package com.corpbank.deal.security;

public record UserPrincipal(String role, String tabNumber) {

    public boolean isManager() {
        return "ROLE_MANAGER".equals(role);
    }

    public String actorIdentifier() {
        return tabNumber != null && !tabNumber.isBlank() ? tabNumber : role;
    }
}
