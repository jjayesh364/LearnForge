package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.security.csrf-cookie-secure=true",
                "server.servlet.session.cookie.secure=true"
        })
@ActiveProfiles("test")
class CsrfProdCookieTests {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private TestSupport testSupport;

    @BeforeEach
    void setUp() {
        testSupport.resetDatabase();
    }

    @Test
    void setsSecureSameSiteLaxReadableXsrfCookieAndHttpOnlySecureSessionCookieInProdConfig() {
        testSupport.createActiveUser("Prod Admin", "prodadmin@u.edu", "AdminPassSecret#2026", UserRole.ADMIN, false);

        ResponseEntity<Map> csrfResponse = restTemplate.getForEntity("/api/v1/auth/csrf", Map.class);
        assertThat(csrfResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(csrfResponse.getBody()).containsEntry("headerName", "X-XSRF-TOKEN");

        List<String> setCookies = csrfResponse.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(setCookies).isNotNull();
        String xsrfSetCookie = setCookies.stream()
                .filter(header -> header.startsWith("XSRF-TOKEN="))
                .findFirst()
                .orElseThrow();

        assertThat(xsrfSetCookie).contains("Secure");
        assertThat(xsrfSetCookie).contains("SameSite=Lax");
        assertThat(xsrfSetCookie).doesNotContain("HttpOnly");

        String xsrfCookiePair = xsrfSetCookie.split(";", 2)[0];
        String xsrfTokenValue = xsrfCookiePair.substring("XSRF-TOKEN=".length());

        // Real HTTP login using Cookie + X-XSRF-TOKEN succeeds over embedded Tomcat
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add(HttpHeaders.COOKIE, xsrfCookiePair);
        headers.add("X-XSRF-TOKEN", xsrfTokenValue);

        HttpEntity<Map<String, String>> loginEntity = new HttpEntity<>(
                Map.of("email", "prodadmin@u.edu", "password", "AdminPassSecret#2026"),
                headers);

        ResponseEntity<Map> loginResponse = restTemplate.postForEntity("/api/v1/auth/login", loginEntity, Map.class);
        assertThat(loginResponse.getStatusCode()).isEqualTo(HttpStatus.OK);

        List<String> loginCookies = loginResponse.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(loginCookies).isNotNull();
        String sessionSetCookie = loginCookies.stream()
                .filter(header -> header.startsWith("ASSESSMENT_SESSION="))
                .findFirst()
                .orElseThrow();

        assertThat(sessionSetCookie).contains("HttpOnly");
        assertThat(sessionSetCookie).contains("Secure");
        assertThat(sessionSetCookie).contains("SameSite=Lax");
    }
}
