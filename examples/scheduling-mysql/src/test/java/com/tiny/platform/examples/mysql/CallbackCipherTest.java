package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.infrastructure.CallbackCipher;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CallbackCipherTest {
    @Test void ciphertextIsBoundToScopeAndAttempt() {
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        var cipher = new CallbackCipher(java.util.Base64.getEncoder().encodeToString(key));
        String token = java.util.UUID.randomUUID().toString();
        String encrypted = cipher.encrypt(token, "PLATFORM:job_1_1");
        assertFalse(encrypted.contains(token));
        assertEquals(token, cipher.decrypt(encrypted, "PLATFORM:job_1_1"));
        assertThrows(SecurityException.class, () -> cipher.decrypt(encrypted, "TENANT:1:job_1_1"));
        assertThrows(SecurityException.class, () -> cipher.decrypt(encrypted, "PLATFORM:job_1_2"));
        assertThrows(SecurityException.class, () -> cipher.decrypt("invalid", "PLATFORM:job_1_1"));
        assertThrows(IllegalArgumentException.class, () -> new CallbackCipher("AA=="));
    }
}
