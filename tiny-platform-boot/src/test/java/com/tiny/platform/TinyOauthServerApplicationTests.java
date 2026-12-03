package com.tiny.platform;

import com.tiny.platform.boot.TinyPlatformBootApplication;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotNull;

class TinyOauthServerApplicationTests {

    @Test
    void applicationClassLoadsWithoutSpringContext() {
        TinyPlatformBootApplication application = new TinyPlatformBootApplication();
        assertNotNull(application);
    }
}
