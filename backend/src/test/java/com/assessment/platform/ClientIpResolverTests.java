package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.assessment.platform.security.ClientIpResolver;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientIpResolverTests {

    @Test
    void ignoresSpoofedXForwardedForWhenNoTrustedProxiesConfigured() {
        ClientIpResolver resolver = new ClientIpResolver(List.of());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.25");
        request.addHeader("X-Forwarded-For", "203.0.113.99");

        assertThat(resolver.resolve(request)).isEqualTo("198.51.100.25");
    }

    @Test
    void ignoresSpoofedXForwardedForFromUntrustedPeerEvenWhenProxiesConfigured() {
        ClientIpResolver resolver = new ClientIpResolver(List.of("127.0.0.1", "10.0.0.0/24"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("198.51.100.25");
        request.addHeader("X-Forwarded-For", "203.0.113.99");

        assertThat(resolver.resolve(request)).isEqualTo("198.51.100.25");
    }

    @Test
    void resolvesRightmostUntrustedClientIpWhenRequestArrivesFromTrustedProxy() {
        ClientIpResolver resolver = new ClientIpResolver(List.of("127.0.0.1", "10.10.0.0/16"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        // Client spoofed leftmost IP (1.2.3.4); trusted edge & internal proxy appended real client + internal hop
        request.addHeader("X-Forwarded-For", "1.2.3.4, 203.0.113.77, 10.10.5.12");

        assertThat(resolver.resolve(request)).isEqualTo("203.0.113.77");
    }

    @Test
    void failsClosedToRemoteAddrWhenForwardedHeaderContainsInvalidLiteral() {
        ClientIpResolver resolver = new ClientIpResolver(List.of("127.0.0.1"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "not-an-ip-address");

        assertThat(resolver.resolve(request)).isEqualTo("127.0.0.1");
    }
}
