package com.corpbank.common.security;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Unified authenticated banking operator or service-account principal across all microservices.
 */
public record CorpBankPrincipal(
        String subject,
        String tabNumber,
        Set<String> roles,
        String departmentCode,
        boolean serviceAccount
) {

    public CorpBankPrincipal {
        subject = trimToNull(subject);
        tabNumber = trimToNull(tabNumber);
        departmentCode = trimToNull(departmentCode);
        roles = normalizeRoles(roles);
    }

    public static CorpBankPrincipal ofUser(String role, String tabNumber) {
        return new CorpBankPrincipal(
                tabNumber != null && !tabNumber.isBlank() ? tabNumber.trim() : role,
                tabNumber,
                role != null && !role.isBlank() ? Set.of(role) : Set.of(),
                null,
                "ROLE_SYSTEM".equalsIgnoreCase(normalizeRoleName(role))
        );
    }

    public static CorpBankPrincipal ofService(String serviceName) {
        return new CorpBankPrincipal(serviceName, null, Set.of("ROLE_SYSTEM"), "INTERNAL", true);
    }

    public boolean hasRole(String role) {
        String normalized = normalizeRoleName(role);
        return normalized != null && roles.contains(normalized);
    }

    public boolean hasAnyRole(String... candidates) {
        if (candidates == null) {
            return false;
        }
        for (String candidate : candidates) {
            if (hasRole(candidate)) {
                return true;
            }
        }
        return false;
    }

    public boolean isManager() {
        return hasRole("ROLE_MANAGER") && !hasRole("ROLE_ADMIN") && !serviceAccount;
    }

    public boolean isAdmin() {
        return hasRole("ROLE_ADMIN");
    }

    public boolean isSystemOrAdmin() {
        return serviceAccount || hasAnyRole("ROLE_SYSTEM", "ROLE_ADMIN");
    }

    public String actorIdentifier() {
        if (tabNumber != null) {
            return tabNumber;
        }
        if (subject != null) {
            return subject;
        }
        return roles.stream().sorted().findFirst().orElse("UNKNOWN");
    }

    public String primaryRole() {
        return roles.stream().sorted().findFirst().orElse("ROLE_UNKNOWN");
    }

    public static String normalizeRoleName(String rawRole) {
        if (rawRole == null || rawRole.isBlank()) {
            return null;
        }
        String upper = rawRole.trim().toUpperCase();
        return upper.startsWith("ROLE_") ? upper : "ROLE_" + upper;
    }

    private static Set<String> normalizeRoles(Collection<String> rawRoles) {
        if (rawRoles == null || rawRoles.isEmpty()) {
            return Set.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String raw : rawRoles) {
            String role = normalizeRoleName(raw);
            if (role != null) {
                normalized.add(role);
            }
        }
        return Set.copyOf(normalized);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    @Override
    public String toString() {
        return "CorpBankPrincipal{subject=" + Objects.toString(subject, "-")
                + ", tabNumber=" + Objects.toString(tabNumber, "-")
                + ", roles=" + roles
                + ", serviceAccount=" + serviceAccount + "}";
    }
}
