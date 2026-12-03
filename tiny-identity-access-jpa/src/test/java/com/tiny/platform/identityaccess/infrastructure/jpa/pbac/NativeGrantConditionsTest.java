package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativeGrantConditionsTest {
    private static final String CONDITION="{\"constant\":true}";
    private static final String AUTHORIZATION="{\"id\":\"reviewed-source\"}";
    @Test void acceptsOnlyExactReviewedSourceState() throws Exception {
        assertTrue(matches(4,4,8,8,9,9,CONDITION,AUTHORIZATION));
        assertFalse(matches(5,4,8,8,9,9,CONDITION,AUTHORIZATION));
        assertFalse(matches(4,4,8,10,9,9,CONDITION,AUTHORIZATION));
        assertFalse(matches(4,4,8,8,9,10,CONDITION,AUTHORIZATION));
        assertFalse(matches(4,4,0,0,9,9,CONDITION,AUTHORIZATION));
    }
    @Test void rejectsConditionOrActivationDocumentTampering() throws Exception {
        assertFalse(matches(4,4,8,8,9,9,"{\"constant\":false}",AUTHORIZATION));
        assertFalse(matches(4,4,8,8,9,9,CONDITION,"{\"id\":\"different\"}"));
        assertFalse(matches(4,4,8,8,9,9,CONDITION,null));
    }
    private static boolean matches(long r,long reviewed,long b,long currentB,long c,long currentC,String condition,String authorization)throws Exception {
        return NativeGrantConditions.matches(r,reviewed,b,currentB,c,currentC,condition,sha(CONDITION),authorization,sha(AUTHORIZATION));
    }
    private static String sha(String value)throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    }
}
