package com.corpbank.client.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Extracts simulated internal banking SSO headers ({@code X-User-Role}, {@code X-User-Tab})
 * into Spring Security's {@link SecurityContextHolder}.
 */
public class HeaderAuthenticationFilter extends OncePerRequestFilter {

    public static final String HEADER_USER_ROLE = "X-User-Role";
    public static final String HEADER_USER_TAB = "X-User-Tab";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String rawRole = request.getHeader(HEADER_USER_ROLE);
        if (rawRole != null && !rawRole.isBlank()
                && SecurityContextHolder.getContext().getAuthentication() == null) {
            String normalizedRole = rawRole.trim().startsWith("ROLE_")
                    ? rawRole.trim()
                    : "ROLE_" + rawRole.trim();
            String rawTab = request.getHeader(HEADER_USER_TAB);
            String tabNumber = rawTab != null && !rawTab.isBlank() ? rawTab.trim() : null;

            UserPrincipal principal = new UserPrincipal(normalizedRole, tabNumber);
            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                    principal,
                    null,
                    List.of(new SimpleGrantedAuthority(normalizedRole))
            );
            SecurityContextHolder.getContext().setAuthentication(authentication);
        }

        filterChain.doFilter(request, response);
    }
}
