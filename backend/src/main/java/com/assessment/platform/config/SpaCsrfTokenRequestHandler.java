package com.assessment.platform.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.function.Supplier;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.util.StringUtils;

/**
 * Official Spring Security 6 SPA CSRF handler:
 * uses BREACH-protected XorCsrfTokenRequestAttributeHandler when resolving request attributes/form params,
 * and plain CsrfTokenRequestAttributeHandler when reading the X-XSRF-TOKEN header populated from the cookie.
 */
public final class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

    private final CsrfTokenRequestHandler plain = new CsrfTokenRequestAttributeHandler();
    private final CsrfTokenRequestHandler xor = new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, Supplier<CsrfToken> csrfToken) {
        this.xor.handle(request, response, csrfToken);
        csrfToken.get();
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        String headerValue = request.getHeader(csrfToken.getHeaderName());
        if (StringUtils.hasText(headerValue)) {
            // Cross-origin SPAs (e.g. Tauri desktop) cannot read the backend's XSRF-TOKEN cookie
            // via document.cookie and therefore send the XOR-masked token returned by /api/v1/auth/csrf.
            String decoded = this.xor.resolveCsrfTokenValue(request, csrfToken);
            if (decoded != null) {
                return decoded;
            }
            return this.plain.resolveCsrfTokenValue(request, csrfToken);
        }
        return this.xor.resolveCsrfTokenValue(request, csrfToken);
    }
}
