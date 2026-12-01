package com.corpbank.common.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Converts a verified internal OAuth2/SSO {@link Jwt} into a {@link CorpBankPrincipal} authentication token.
 */
public class CorpBankJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    public static final Set<String> RECOGNIZED_ROLES = Set.of(
            "ROLE_MANAGER",
            "ROLE_ANALYST",
            "ROLE_UNDERWRITER",
            "ROLE_ADMIN",
            "ROLE_SYSTEM",
            "ROLE_AUDITOR",
            "ROLE_MONITORING"
    );

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        String subject = jwt.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new BadCredentialsException("JWT token missing subject (sub) claim");
        }

        Set<String> normalizedRoles = extractRecognizedRoles(jwt);
        if (normalizedRoles.isEmpty()) {
            throw new BadCredentialsException("JWT token contains no recognized CorpBank roles");
        }

        String tabNumber = jwt.getClaimAsString("tab_number");
        String departmentCode = jwt.getClaimAsString("department_code");
        Boolean serviceClaim = jwt.getClaim("service_account");
        boolean serviceAccount = Boolean.TRUE.equals(serviceClaim) || normalizedRoles.contains("ROLE_SYSTEM");

        CorpBankPrincipal principal = new CorpBankPrincipal(
                subject,
                tabNumber,
                normalizedRoles,
                departmentCode,
                serviceAccount
        );

        List<GrantedAuthority> authorities = principal.roles().stream()
                .<GrantedAuthority>map(SimpleGrantedAuthority::new)
                .toList();

        return new UsernamePasswordAuthenticationToken(principal, jwt, authorities);
    }

    private Set<String> extractRecognizedRoles(Jwt jwt) {
        Set<String> candidateRoles = new LinkedHashSet<>();

        Object rolesClaim = jwt.getClaims().get("roles");
        collectClaimValues(rolesClaim, candidateRoles);

        String singleRole = jwt.getClaimAsString("role");
        if (singleRole != null && !singleRole.isBlank()) {
            candidateRoles.add(singleRole);
        }

        Object realmAccess = jwt.getClaims().get("realm_access");
        if (realmAccess instanceof Map<?, ?> map) {
            collectClaimValues(map.get("roles"), candidateRoles);
        }

        Set<String> recognized = new LinkedHashSet<>();
        for (String raw : candidateRoles) {
            String normalized = CorpBankPrincipal.normalizeRoleName(raw);
            if (normalized != null && RECOGNIZED_ROLES.contains(normalized)) {
                recognized.add(normalized);
            }
        }
        return recognized;
    }

    private void collectClaimValues(Object claimValue, Set<String> target) {
        if (claimValue instanceof Collection<?> items) {
            for (Object item : items) {
                if (item != null) {
                    target.add(item.toString());
                }
            }
        } else if (claimValue instanceof String str && !str.isBlank()) {
            for (String token : str.split("[,\\s]+")) {
                if (!token.isBlank()) {
                    target.add(token);
                }
            }
        }
    }
}
