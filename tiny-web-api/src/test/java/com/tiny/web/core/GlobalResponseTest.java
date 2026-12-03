package com.tiny.web.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class GlobalResponseTest {

    @Test
    void keepsSuccessAndErrorContractsStable() {
        GlobalResponse<String> success = GlobalResponse.ok("value");
        assertEquals(200, success.getCode());
        assertEquals("value", success.getData());
        assertNull(success.getStatus());

        GlobalResponse<Void> error = GlobalResponse.error(ResponseCode.ACCESS_DENIED);
        assertEquals(1101, error.getCode());
        assertEquals(HttpStatus.FORBIDDEN.value(), error.getStatus());
    }
}
