package com.cabinet.common.security;

import com.cabinet.common.config.AppProperties;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Default-deny, stateless Bearer-token security. Public: health, (dev-profile) API docs and the account
 * endpoints that work without a session. Method security ({@code @PreAuthorize}) is enabled for role checks,
 * and services add ownership checks.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    /** Endpoints that must work without a session (all POST). {@code /auth/phone/verify} is NOT public. */
    static final String[] PUBLIC_AUTH_POSTS = {
            "/api/v1/auth/register",
            "/api/v1/auth/verify-email",
            "/api/v1/auth/resend-verification",
            "/api/v1/auth/login",
            "/api/v1/auth/forgot-password",
            "/api/v1/auth/reset-password",
            "/api/v1/auth/reset-password/check"};   // OBS-09/18: link check, no login (the token is the credential)

    /** Stripe webhook endpoint (Phase 6), verified by signature in StripeWebhookController. */
    public static final String STRIPE_WEBHOOK = "/api/v1/payments/stripe/webhook";

    /** Help assistant (optional AI, G-33): answers from the user guide only, no application data. */
    public static final String HELP_ASSISTANT = "/api/v1/assistant/help";

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                   AccountJwtAuthenticationConverter jwtConverter,
                                                   ProblemDetailsSecurityHandlers problemHandlers) throws Exception {
        http
                // Bearer tokens in the Authorization header, no cookies: CSRF protection is not applicable.
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        // Only reachable when springdoc is enabled (dev profile); disabled elsewhere.
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        .requestMatchers(HttpMethod.POST, PUBLIC_AUTH_POSTS).permitAll()
                        // Stripe webhook (Phase 6): no JWT; authenticated by its Stripe signature instead
                        .requestMatchers(HttpMethod.POST, STRIPE_WEBHOOK).permitAll()
                        // Optional help assistant (G-33): visitors may ask how to use the application; a token, when
                        // sent, is still verified and gives the role. The statistics assistant stays authenticated.
                        .requestMatchers(HttpMethod.POST, HELP_ASSISTANT).permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(rs -> rs
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtConverter))
                        .authenticationEntryPoint(problemHandlers)
                        .accessDeniedHandler(problemHandlers))
                .addFilterAfter(new PasswordChangeRequiredFilter(), BearerTokenAuthenticationFilter.class)
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(problemHandlers)
                        .accessDeniedHandler(problemHandlers))
                .headers(h -> h
                        .frameOptions(f -> f.deny())
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.NO_REFERRER)));
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoders.argon2id();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(AppProperties props) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(props.cors().allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "Idempotency-Key"));
        cors.setExposedHeaders(List.of("Content-Disposition", "Location", "Retry-After"));   // downloads, created, retry
        cors.setAllowCredentials(false);                                       // no cookies
        cors.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }
}
