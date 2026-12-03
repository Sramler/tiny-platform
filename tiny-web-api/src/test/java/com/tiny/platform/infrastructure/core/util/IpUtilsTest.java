package com.tiny.platform.infrastructure.core.util;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.assertj.core.api.Assertions.assertThat;

class IpUtilsTest {
    @Test
    void ignoresAllUntrustedForwardingHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("192.0.2.10");
        for (String header : new String[]{"X-Forwarded-For", "X-Real-IP", "Forwarded",
                "Proxy-Client-IP", "WL-Proxy-Client-IP", "HTTP_CLIENT_IP", "HTTP_X_FORWARDED_FOR"}) {
            request.addHeader(header, "198.51.100.42");
        }
        assertThat(IpUtils.getClientIp(request)).isEqualTo("192.0.2.10");
        assertThat(IpUtils.getClientIp(null)).isEqualTo("unknown");
    }
}
