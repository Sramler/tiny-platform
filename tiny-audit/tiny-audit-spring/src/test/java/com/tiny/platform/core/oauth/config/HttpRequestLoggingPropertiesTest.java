package com.tiny.platform.core.oauth.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HttpRequestLoggingPropertiesTest {

    @Test
    void shouldSupportLoggingPropertiesAndExcludedPaths() {
        HttpRequestLoggingProperties p = new HttpRequestLoggingProperties();

        p.setEnabled(false);
        p.setIncludeRequestBody(true);
        p.setIncludeResponseBody(true);
        p.setMaxBodyLength(2048);
        p.setExcludedPathPrefixes(List.of("/a", "/b"));

        assertThat(p.isEnabled()).isFalse();
        assertThat(p.isIncludeRequestBody()).isTrue();
        assertThat(p.isIncludeResponseBody()).isTrue();
        assertThat(p.getMaxBodyLength()).isEqualTo(2048);
        assertThat(p.getExcludedPathPrefixes()).containsExactly("/a", "/b");

    }

}
