package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.assessment.platform.config.CorsProperties;
import com.assessment.platform.config.SecurityConfig;
import com.assessment.platform.entity.UserRole;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.security.csrf-cookie-secure=true",
                "app.security.csrf-cookie-same-site=none",
                "server.servlet.session.cookie.secure=true",
                "server.servlet.session.cookie.same-site=none",
                "app.cors.allowed-origins=http://tauri.localhost"
        })
@ActiveProfiles("test")
class TauriDesktopCorsAndCookieTests {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private TestSupport testSupport;

    @BeforeEach
    void setUp() {
        testSupport.resetDatabase();
    }

    @Test
    void setsSameSiteNoneSecureCookiesAndAllowsCredentialedTauriOriginWithCsrf() {
        testSupport.createActiveUser("Desktop Student", "desktop@u.edu", "StudentPassSecret#2026", UserRole.STUDENT, false);

        HttpHeaders csrfHeaders = new HttpHeaders();
        csrfHeaders.setOrigin("http://tauri.localhost");
        ResponseEntity<Map> csrfResponse = restTemplate.exchange(
                "/api/v1/auth/csrf",
                HttpMethod.GET,
                new HttpEntity<>(csrfHeaders),
                Map.class);

        assertThat(csrfResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(csrfResponse.getHeaders().getAccessControlAllowOrigin()).isEqualTo("http://tauri.localhost");
        assertThat(csrfResponse.getHeaders().getAccessControlAllowCredentials()).isTrue();

        List<String> setCookies = csrfResponse.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(setCookies).isNotNull();
        String xsrfSetCookie = setCookies.stream()
                .filter(header -> header.startsWith("XSRF-TOKEN="))
                .findFirst()
                .orElseThrow();

        assertThat(xsrfSetCookie).contains("Secure");
        assertThat(xsrfSetCookie).contains("SameSite=None");
        assertThat(xsrfSetCookie).doesNotContain("HttpOnly");

        String xsrfCookiePair = xsrfSetCookie.split(";", 2)[0];
        String xsrfTokenValue = xsrfCookiePair.substring("XSRF-TOKEN=".length());

        // Missing CSRF token must still be rejected
        HttpHeaders noCsrfHeaders = new HttpHeaders();
        noCsrfHeaders.setContentType(MediaType.APPLICATION_JSON);
        noCsrfHeaders.setOrigin("http://tauri.localhost");
        noCsrfHeaders.add(HttpHeaders.COOKIE, xsrfCookiePair);
        ResponseEntity<Map> missingCsrfResp = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new HttpEntity<>(Map.of("email", "desktop@u.edu", "password", "StudentPassSecret#2026"), noCsrfHeaders),
                Map.class);
        assertThat(missingCsrfResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Valid CSRF + Tauri origin succeeds and sets SameSite=None; Secure; HttpOnly session cookie
        HttpHeaders loginHeaders = new HttpHeaders();
        loginHeaders.setContentType(MediaType.APPLICATION_JSON);
        loginHeaders.setOrigin("http://tauri.localhost");
        loginHeaders.add(HttpHeaders.COOKIE, xsrfCookiePair);
        loginHeaders.add("X-XSRF-TOKEN", xsrfTokenValue);

        ResponseEntity<Map> loginResponse = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new HttpEntity<>(Map.of("email", "desktop@u.edu", "password", "StudentPassSecret#2026"), loginHeaders),
                Map.class);

        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(loginResponse.getHeaders().getAccessControlAllowOrigin()).isEqualTo("http://tauri.localhost");
        assertThat(loginResponse.getHeaders().getAccessControlAllowCredentials()).isTrue();

        List<String> loginCookies = loginResponse.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(loginCookies).isNotNull();
        String sessionSetCookie = loginCookies.stream()
                .filter(header -> header.startsWith("ASSESSMENT_SESSION="))
                .findFirst()
                .orElseThrow();

        assertThat(sessionSetCookie).contains("HttpOnly");
        assertThat(sessionSetCookie).contains("Secure");
        assertThat(sessionSetCookie).contains("SameSite=None");

        // Cross-origin SPAs cannot read document.cookie on the backend domain and send the JSON token from /api/v1/auth/csrf
        String jsonCsrfToken = String.valueOf(csrfResponse.getBody().get("token"));
        assertThat(jsonCsrfToken).isNotBlank().isNotEqualTo(xsrfTokenValue);

        HttpHeaders jsonTokenLoginHeaders = new HttpHeaders();
        jsonTokenLoginHeaders.setContentType(MediaType.APPLICATION_JSON);
        jsonTokenLoginHeaders.setOrigin("http://tauri.localhost");
        jsonTokenLoginHeaders.add(HttpHeaders.COOKIE, xsrfCookiePair);
        jsonTokenLoginHeaders.add("X-XSRF-TOKEN", jsonCsrfToken);

        ResponseEntity<Map> jsonTokenLoginResp = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new HttpEntity<>(Map.of("email", "desktop@u.edu", "password", "StudentPassSecret#2026"), jsonTokenLoginHeaders),
                Map.class);
        assertThat(jsonTokenLoginResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        // Forged CSRF token must still be rejected
        HttpHeaders forgedHeaders = new HttpHeaders();
        forgedHeaders.setContentType(MediaType.APPLICATION_JSON);
        forgedHeaders.setOrigin("http://tauri.localhost");
        forgedHeaders.add(HttpHeaders.COOKIE, xsrfCookiePair);
        forgedHeaders.add("X-XSRF-TOKEN", "forged-invalid-token");

        ResponseEntity<Map> forgedResp = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new HttpEntity<>(Map.of("email", "desktop@u.edu", "password", "StudentPassSecret#2026"), forgedHeaders),
                Map.class);
        assertThat(forgedResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // Mismatched cookie and header (valid UUID format but different from cookie) must be rejected
        HttpHeaders mismatchedHeaders = new HttpHeaders();
        mismatchedHeaders.setContentType(MediaType.APPLICATION_JSON);
        mismatchedHeaders.setOrigin("http://tauri.localhost");
        mismatchedHeaders.add(HttpHeaders.COOKIE, xsrfCookiePair);
        mismatchedHeaders.add("X-XSRF-TOKEN", "00000000-0000-4000-8000-000000000000");

        ResponseEntity<Map> mismatchedResp = restTemplate.postForEntity(
                "/api/v1/auth/login",
                new HttpEntity<>(Map.of("email", "desktop@u.edu", "password", "StudentPassSecret#2026"), mismatchedHeaders),
                Map.class);
        assertThat(mismatchedResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void rejectsUntrustedOriginAndWildcardCredentialedCors() {
        HttpHeaders untrustedHeaders = new HttpHeaders();
        untrustedHeaders.setOrigin("https://evil.example");
        ResponseEntity<String> resp = restTemplate.exchange(
                "/api/v1/auth/csrf",
                HttpMethod.GET,
                new HttpEntity<>(untrustedHeaders),
                String.class);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(resp.getHeaders().getAccessControlAllowOrigin()).isNull();

        CorsProperties wildcardProps = new CorsProperties();
        wildcardProps.setAllowedOrigins(List.of("*"));
        SecurityConfig config = new SecurityConfig();
        assertThatThrownBy(() -> config.corsConfigurationSource(wildcardProps))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Wildcard CORS origins");
    }
}
