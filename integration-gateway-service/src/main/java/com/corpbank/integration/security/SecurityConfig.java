package com.corpbank.integration.security;

import com.corpbank.common.security.CorpBankHttpSecurityConfigurer;
import com.corpbank.common.security.CorpBankJwtSupport;
import com.corpbank.common.security.CorpBankPrincipal;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.RequestInterceptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

import java.time.Duration;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            ObjectMapper objectMapper,
            Environment environment,
            ObjectProvider<JwtDecoder> jwtDecoderProvider,
            @Value("${corp.security.jwt-hmac-secret:}") String jwtHmacSecret) throws Exception {

        JwtDecoder jwtDecoder = jwtDecoderProvider.getIfAvailable();
        if (jwtDecoder == null && jwtHmacSecret != null && !jwtHmacSecret.isBlank()) {
            jwtDecoder = CorpBankJwtSupport.createHmacJwtDecoder(jwtHmacSecret);
        }

        return CorpBankHttpSecurityConfigurer.buildFilterChain(
                http,
                objectMapper,
                environment,
                jwtDecoder,
                auth -> auth.requestMatchers("/api/v1/**")
                        .hasAnyRole("MANAGER", "ANALYST", "UNDERWRITER", "ADMIN", "AUDITOR", "SYSTEM")
        );
    }

    @Bean
    public RequestInterceptor internalServiceJwtFeignInterceptor(
            @Value("${corp.security.jwt-hmac-secret:}") String jwtHmacSecret) {
        return template -> {
            if (jwtHmacSecret == null || jwtHmacSecret.isBlank()) {
                return;
            }
            String targetName = template.feignTarget() != null ? template.feignTarget().name() : "";
            // Never forward internal service JWTs to external risk bureaus.
            if ("client-profile-client".equals(targetName) || "deal-application-client".equals(targetName)) {
                String token = CorpBankJwtSupport.mintToken(
                        jwtHmacSecret,
                        "corpbank-internal-s2s",
                        CorpBankPrincipal.ofService("integration-gateway-service"),
                        Duration.ofMinutes(2)
                );
                template.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
            }
        };
    }
}
