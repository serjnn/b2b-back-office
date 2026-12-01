package com.corpbank.common.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorpBankSecurityTest {

    private static final String TEST_SECRET = "corp-bank-test-jwt-hmac-secret-2026-min-32-bytes";

    @Test
    void shouldMintDecodeAndConvertJwtToCorpBankPrincipal() {
        CorpBankPrincipal source = new CorpBankPrincipal(
                "ivanov.s",
                "MGR001",
                Set.of("MANAGER"),
                "CORP-MSK",
                false
        );
        String token = CorpBankJwtSupport.mintToken(TEST_SECRET, "corpbank-sso", source, Duration.ofMinutes(5));

        JwtDecoder decoder = CorpBankJwtSupport.createHmacJwtDecoder(TEST_SECRET);
        Jwt decoded = decoder.decode(token);

        CorpBankJwtAuthenticationConverter converter = new CorpBankJwtAuthenticationConverter();
        AbstractAuthenticationToken auth = converter.convert(decoded);

        assertThat(auth.getPrincipal()).isInstanceOf(CorpBankPrincipal.class);
        CorpBankPrincipal principal = (CorpBankPrincipal) auth.getPrincipal();
        assertThat(principal.subject()).isEqualTo("ivanov.s");
        assertThat(principal.tabNumber()).isEqualTo("MGR001");
        assertThat(principal.departmentCode()).isEqualTo("CORP-MSK");
        assertThat(principal.isManager()).isTrue();
        assertThat(principal.serviceAccount()).isFalse();
        assertThat(auth.getAuthorities()).extracting("authority").containsExactly("ROLE_MANAGER");
    }

    @Test
    void shouldRejectJwtWithoutRecognizedRoles() {
        Jwt jwt = new Jwt(
                "tok",
                Instant.now(),
                Instant.now().plusSeconds(60),
                Map.of("alg", "HS256"),
                Map.of("sub", "user1", "roles", List.of("ROLE_GUEST"))
        );
        CorpBankJwtAuthenticationConverter converter = new CorpBankJwtAuthenticationConverter();

        assertThatThrownBy(() -> converter.convert(jwt))
                .isInstanceOf(BadCredentialsException.class);
    }

    @Test
    void shouldRejectMockAuthInProdProfileAndFilterUnrecognizedRolesInDev() throws Exception {
        MockEnvironment prodEnv = new MockEnvironment().withProperty("corp.security.mock-headers-enabled", "true");
        prodEnv.setActiveProfiles("prod");
        assertThatThrownBy(() -> CorpBankHttpSecurityConfigurer.isMockHeaderAuthActive(prodEnv))
                .isInstanceOf(IllegalStateException.class);

        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("local-mock-auth");
        assertThat(CorpBankHttpSecurityConfigurer.isMockHeaderAuthActive(devEnv)).isTrue();

        SecurityContextHolder.clearContext();
        LocalMockHeaderAuthenticationFilter filter = new LocalMockHeaderAuthenticationFilter();
        MockHttpServletRequest badRoleReq = new MockHttpServletRequest();
        badRoleReq.addHeader("X-User-Role", "ROLE_SUPERUSER");
        filter.doFilter(badRoleReq, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();

        MockHttpServletRequest validReq = new MockHttpServletRequest();
        validReq.addHeader("X-User-Role", "ROLE_ANALYST");
        validReq.addHeader("X-User-Tab", "ANL001");
        filter.doFilter(validReq, new MockHttpServletResponse(), new MockFilterChain());
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal())
                .isInstanceOf(CorpBankPrincipal.class);
        CorpBankPrincipal p = (CorpBankPrincipal) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        assertThat(p.tabNumber()).isEqualTo("ANL001");
        assertThat(p.hasRole("ROLE_ANALYST")).isTrue();
        SecurityContextHolder.clearContext();
    }
}
