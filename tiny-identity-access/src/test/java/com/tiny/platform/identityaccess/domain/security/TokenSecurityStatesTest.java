package com.tiny.platform.identityaccess.domain.security;
import java.time.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class TokenSecurityStatesTest {
    @Test void preservesExistingTokenSecurityV1WireFingerprintAndPreciseNotBefore(){
        var cutoff=LocalDateTime.of(2026,10,8,0,0,0,123000000);
        var state=TokenSecurityStates.effective(7,9L,"TENANT",9L,2,5,LocalDateTime.of(1970,1,1,0,0),cutoff);
        assertEquals("5a010b67b30282d1bf10326d424693589e5641f29fb7e1f499b17d06a2498844",state.tokenSecurityVersion());assertEquals(cutoff,state.tokenNotBefore());
        assertThrows(IllegalArgumentException.class,()->TokenSecurityStates.effective(7,9L,"DEPT",9L,2,5,cutoff,cutoff));
        assertThrows(IllegalArgumentException.class,()->TokenSecurityStates.effective(7,9L,"TENANT",8L,2,5,cutoff,cutoff));
    }
}
