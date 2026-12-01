package com.corpbank.deal.security;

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
                        .hasAnyRole("MANAGER", "ANALYST", "UNDERWRITER", "ADMIN", "SYSTEM")
        );
    }

    @Bean
    public RequestInterceptor clientProfileJwtFeignInterceptor(
            @Value("${corp.security.jwt-hmac-secret:}") String jwtHmacSecret) {
        return template -> {
            if (jwtHmacSecret == null || jwtHmacSecret.isBlank()) {
                return;
            }
            String token = CorpBankJwtSupport.mintToken(
                    jwtHmacSecret,
                    "corpbank-internal-s2s",
                    CorpBankPrincipal.ofService("deal-application-service"),
                    Duration.ofMinutes(2)
            );
            template.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        };
    }
}
