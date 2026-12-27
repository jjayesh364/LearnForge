package com.assessment.platform.config;

import com.assessment.platform.audit.AuditService;
import com.assessment.platform.exception.ApiError;
import com.assessment.platform.repository.UserRepository;
import com.assessment.platform.security.ActiveUserValidationFilter;
import com.assessment.platform.security.ClientIpResolver;
import com.assessment.platform.security.LoginRateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.session.HttpSessionEventPublisher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private static final String CSP_POLICY =
            "default-src 'self'; "
            + "script-src 'self'; "
            + "style-src 'self'; "
            + "img-src 'self' data:; "
            + "font-src 'self'; "
            + "connect-src 'self'; "
            + "object-src 'none'; "
            + "base-uri 'none'; "
            + "frame-ancestors 'none'; "
            + "form-action 'self'";

    @Bean
    public PasswordEncoder passwordEncoder() {
        // Argon2id with OWASP-recommended parameters (16B salt, 32B hash, 16MB memory, 2 iterations)
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration configuration) throws Exception {
        return configuration.getAuthenticationManager();
    }

    @Bean
    public SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    public HttpSessionEventPublisher httpSessionEventPublisher() {
        return new HttpSessionEventPublisher();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            CorsConfigurationSource corsConfigurationSource,
            LoginRateLimiter loginRateLimiter,
            ClientIpResolver clientIpResolver,
            AuditService auditService,
            UserRepository userRepository,
            SecurityContextRepository securityContextRepository,
            ObjectMapper objectMapper,
            @Value("${app.security.csrf-cookie-secure:${SESSION_COOKIE_SECURE:false}}") boolean csrfCookieSecure,
            @Value("${app.security.csrf-cookie-same-site:${CSRF_COOKIE_SAME_SITE:${SESSION_COOKIE_SAME_SITE:lax}}}") String csrfCookieSameSite) throws Exception {

        String normalizedCsrfSameSite = normalizeSameSite(csrfCookieSameSite, csrfCookieSecure);

        RateLimitFilter rateLimitFilter =
                new RateLimitFilter(loginRateLimiter, clientIpResolver, auditService, objectMapper);
        ActiveUserValidationFilter activeUserValidationFilter =
                new ActiveUserValidationFilter(userRepository, objectMapper);

        CookieCsrfTokenRepository csrfTokenRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfTokenRepository.setCookiePath("/");
        csrfTokenRepository.setCookieCustomizer(cookie -> cookie
                .sameSite(normalizedCsrfSameSite)
                .secure(csrfCookieSecure));

        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource))
            .csrf(csrf -> csrf
                .csrfTokenRepository(csrfTokenRepository)
                .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler()))
            .securityContext(context -> context.securityContextRepository(securityContextRepository))
            .sessionManagement(session -> session
                .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                .sessionFixation(fixation -> fixation.changeSessionId()))
            .formLogin(form -> form.disable())
            .httpBasic(basic -> basic.disable())
            .logout(logout -> logout.disable())
            .headers(headers -> headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(CSP_POLICY))
                .frameOptions(frame -> frame.deny())
                .contentTypeOptions(contentType -> {})
                .referrerPolicy(referrer -> referrer
                    .policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .permissionsPolicyHeader(permissions -> permissions
                    .policy("camera=(), geolocation=(), microphone=()")))
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint((request, response, authException) ->
                    writeJsonError(response, objectMapper, HttpStatus.UNAUTHORIZED,
                        "AUTHENTICATION_REQUIRED", "Authentication is required.", request.getRequestURI()))
                .accessDeniedHandler((request, response, accessDeniedException) ->
                    writeJsonError(response, objectMapper, HttpStatus.FORBIDDEN,
                        "ACCESS_DENIED", "You do not have permission to access this resource.", request.getRequestURI())))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.GET, "/api/v1/health", "/actuator/health", "/api/v1/auth/csrf").permitAll()
                .requestMatchers(HttpMethod.POST,
                        "/api/v1/auth/login",
                        "/api/v1/auth/activate",
                        "/api/v1/auth/forgot-password",
                        "/api/v1/auth/resend-activation").permitAll()
                .requestMatchers("/api/v1/auth/me", "/api/v1/auth/logout", "/api/v1/auth/change-password").authenticated()
                .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/v1/faculty/**").hasRole("FACULTY")
                .requestMatchers("/api/v1/student/**").hasRole("STUDENT")
                .anyRequest().denyAll())
            .addFilterBefore(rateLimitFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(activeUserValidationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(CorsProperties corsProperties) {
        List<String> origins = corsProperties.getAllowedOrigins();
        if (origins != null && origins.stream().anyMatch(origin -> origin != null && origin.contains("*"))) {
            throw new IllegalStateException("Wildcard CORS origins are forbidden when allowCredentials=true");
        }
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(origins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Content-Type", "X-XSRF-TOKEN", "Accept"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", configuration);
        return source;
    }

    private static String normalizeSameSite(String sameSite, boolean secure) {
        String trimmed = sameSite == null ? "" : sameSite.trim();
        if ("lax".equalsIgnoreCase(trimmed)) {
            return "Lax";
        }
        if ("strict".equalsIgnoreCase(trimmed)) {
            return "Strict";
        }
        if ("none".equalsIgnoreCase(trimmed)) {
            if (!secure) {
                throw new IllegalStateException("SameSite=None requires Secure=true on CSRF cookie");
            }
            return "None";
        }
        throw new IllegalStateException("Unsupported CSRF cookie SameSite value: " + sameSite);
    }

    private static void writeJsonError(
            HttpServletResponse response,
            ObjectMapper objectMapper,
            HttpStatus status,
            String errorCode,
            String message,
            String path) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(
                response.getWriter(),
                new ApiError(Instant.now(), status.value(), errorCode, message, path, null));
    }
}
