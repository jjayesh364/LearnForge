package com.assessment.platform.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Resolves the client IP address without blindly trusting X-Forwarded-For headers.
 * Forwarded headers are inspected only when the immediate TCP peer (remoteAddr) matches an
 * explicitly configured trusted proxy IP or CIDR block, walking X-Forwarded-For right-to-left
 * and stripping trusted hops.
 */
@Component
public class ClientIpResolver {

    private static final int MAX_IP_LENGTH = 64;
    private static final Pattern IPV4_LITERAL = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$");
    private static final Pattern IPV6_LITERAL = Pattern.compile(
            "^[0-9a-fA-F:.]+(%[a-zA-Z0-9._-]+)?$");

    private final List<IpAddressMatcher> trustedProxyMatchers;

    @Autowired
    public ClientIpResolver(
            @Value("${app.security.trusted-proxies:}") List<String> trustedProxyCidrs) {
        if (trustedProxyCidrs == null || trustedProxyCidrs.isEmpty()) {
            this.trustedProxyMatchers = List.of();
            return;
        }
        List<IpAddressMatcher> matchers = new ArrayList<>();
        for (String entry : trustedProxyCidrs) {
            if (StringUtils.hasText(entry)) {
                matchers.add(new IpAddressMatcher(entry.trim()));
            }
        }
        this.trustedProxyMatchers = Collections.unmodifiableList(matchers);
    }

    public String resolve(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String remoteAddr = normalizeCandidate(request.getRemoteAddr());
        if (!StringUtils.hasText(remoteAddr)) {
            return "unknown";
        }

        if (!isTrustedProxy(remoteAddr)) {
            return truncate(remoteAddr);
        }

        String forwarded = request.getHeader("X-Forwarded-For");
        if (!StringUtils.hasText(forwarded)) {
            return truncate(remoteAddr);
        }

        String[] hops = forwarded.split(",");
        for (int i = hops.length - 1; i >= 0; i--) {
            String candidate = normalizeCandidate(hops[i]);
            if (!isValidIpLiteral(candidate)) {
                // Fail closed if the rightmost untrusted hop is malformed/forged
                return truncate(remoteAddr);
            }
            if (!isTrustedProxy(candidate)) {
                return truncate(candidate);
            }
        }

        return truncate(remoteAddr);
    }

    private boolean isTrustedProxy(String ip) {
        if (trustedProxyMatchers.isEmpty() || !isValidIpLiteral(ip)) {
            return false;
        }
        for (IpAddressMatcher matcher : trustedProxyMatchers) {
            if (matcher.matches(ip)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeCandidate(String value) {
        if (!StringUtils.hasText(value)) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length() > 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static boolean isValidIpLiteral(String candidate) {
        if (!StringUtils.hasText(candidate) || candidate.length() > MAX_IP_LENGTH) {
            return false;
        }
        if (IPV4_LITERAL.matcher(candidate).matches()) {
            return true;
        }
        return candidate.contains(":")
                && !candidate.startsWith(":::")
                && IPV6_LITERAL.matcher(candidate).matches();
    }

    private static String truncate(String value) {
        return value.length() > MAX_IP_LENGTH ? value.substring(0, MAX_IP_LENGTH) : value;
    }
}
