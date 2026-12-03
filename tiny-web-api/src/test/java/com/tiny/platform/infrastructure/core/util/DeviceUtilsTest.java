package com.tiny.platform.infrastructure.core.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class DeviceUtilsTest {
    @Test
    void readsUserAgentWithoutTrustingOtherHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X) Chrome/130.0");
        assertThat(DeviceUtils.getDeviceInfo(request)).isEqualTo("macOS / Chrome");
        assertThat(DeviceUtils.getDeviceInfo(null)).isEqualTo("unknown");
    }
}
