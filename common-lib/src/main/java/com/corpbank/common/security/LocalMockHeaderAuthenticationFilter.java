package com.corpbank.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Set;

/**
 * Development/local-testing authentication filter for simulated SSO headers ({@code X-User-Role}, {@code X-User-Tab}).
 *
 * <p>NEVER active in default or {@code prod} profiles; must only be enabled explicitly under
 * {@code local-mock-auth}.
 */
public class LocalMockHeaderAuthenticationFilter extends OncePerRequestFilter {

    public static final String HEADER_USER_ROLE = "X-User-Role";
    public static final String HEADER_USER_TAB = "X-User-Tab";
    public static final String HEADER_USER_DEPT = "X-User-Dept";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String rawRole = request.getHeader(HEADER_USER_ROLE);
        if (rawRole != null && !rawRole.isBlank()
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            String normalizedRole = CorpBankPrincipal.normalizeRoleName(rawRole);
            if (normalizedRole != null && CorpBankJwtAuthenticationConverter.RECOGNIZED_ROLES.contains(normalizedRole)) {
                String rawTab = request.getHeader(HEADER_USER_TAB);
                String rawDept = request.getHeader(HEADER_USER_DEPT);
                String tabNumber = rawTab != null && !rawTab.isBlank() ? rawTab.trim() : null;
                String dept = rawDept != null && !rawDept.isBlank() ? rawDept.trim() : null;
                boolean serviceAccount = "ROLE_SYSTEM".equals(normalizedRole);

                CorpBankPrincipal principal = new CorpBankPrincipal(
                        tabNumber != null ? tabNumber : normalizedRole,
                        tabNumber,
                        Set.of(normalizedRole),
                        dept,
                        serviceAccount
                );
                List<GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority(normalizedRole));
                UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                        principal, null, authorities);
                SecurityContextHolder.getContext().setAuthentication(auth);
            }
        }

        filterChain.doFilter(request, response);
    }
}
