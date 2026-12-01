package com.corpbank.common.security;

import com.corpbank.common.api.ApiErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * Shared Zero-Trust HTTP security chain builder used across all B2B banking API microservices.
 *
 * <p>Enforces stateless JWT Bearer authentication by default, restricts {@code /actuator/**}
 * operational metrics endpoints, and only mounts {@link LocalMockHeaderAuthenticationFilter} when
 * the explicit {@code local-mock-auth} profile is active (never in {@code prod}).
 */
public final class CorpBankHttpSecurityConfigurer {

    private CorpBankHttpSecurityConfigurer() {
    }

    public static boolean isMockHeaderAuthActive(Environment environment) {
        boolean prodActive = environment.acceptsProfiles(Profiles.of("prod"));
        boolean mockProfile = environment.acceptsProfiles(Profiles.of("local-mock-auth"));
        boolean mockProp = Boolean.parseBoolean(environment.getProperty("corp.security.mock-headers-enabled", "false"));
        if (prodActive && (mockProfile || mockProp)) {
            throw new IllegalStateException("Mock header authentication is strictly forbidden when 'prod' profile is active");
        }
        return mockProfile || mockProp;
    }

    public static SecurityFilterChain buildFilterChain(
            HttpSecurity http,
            ObjectMapper objectMapper,
            Environment environment,
            JwtDecoder jwtDecoderOrNull,
            Customizer<AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry> apiAuthorization)
            throws Exception {

        boolean mockHeadersEnabled = isMockHeaderAuthActive(environment);

        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers("/actuator/health", "/actuator/health/**").permitAll();
                    auth.requestMatchers("/actuator/**").hasAnyRole("MONITORING", "ADMIN");
                    apiAuthorization.customize(auth);
                    auth.anyRequest().authenticated();
                })
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            String message = mockHeadersEnabled
                                    ? "Missing or invalid Bearer JWT or X-User-Role authentication"
                                    : "Missing or invalid Bearer JWT token";
                            objectMapper.writeValue(response.getOutputStream(), ApiErrorResponse.of(
                                    401, "Unauthorized", message, request.getRequestURI(), "UNAUTHORIZED"));
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            objectMapper.writeValue(response.getOutputStream(), ApiErrorResponse.of(
                                    403, "Forbidden", accessDeniedException.getMessage(), request.getRequestURI(), "FORBIDDEN"));
                        })
                );

        if (jwtDecoderOrNull != null) {
            CorpBankJwtAuthenticationConverter converter = new CorpBankJwtAuthenticationConverter();
            http.oauth2ResourceServer(oauth2 -> oauth2
                    .jwt(jwt -> jwt.decoder(jwtDecoderOrNull).jwtAuthenticationConverter(converter))
                    .authenticationEntryPoint((request, response, authException) -> {
                        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                        objectMapper.writeValue(response.getOutputStream(), ApiErrorResponse.of(
                                401, "Unauthorized", "Invalid or missing Bearer JWT token", request.getRequestURI(), "UNAUTHORIZED"));
                    })
            );
        }

        if (mockHeadersEnabled) {
            LocalMockHeaderAuthenticationFilter mockFilter = new LocalMockHeaderAuthenticationFilter();
            if (jwtDecoderOrNull != null) {
                http.addFilterAfter(mockFilter, BearerTokenAuthenticationFilter.class);
            } else {
                http.addFilterBefore(mockFilter, UsernamePasswordAuthenticationFilter.class);
            }
        }

        return http.build();
    }
}
