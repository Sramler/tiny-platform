package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.FieldAccess;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class FieldRulesCodecTest {
    final FieldRulesCodec codec=new FieldRulesCodec();
    @Test void explicitEmptyIsPreservedAndCanonicalOrderIsStable(){
        assertEquals(new FieldAccess.Rules(Set.of(),Set.of()),codec.decode("{\"readable\":[],\"writable\":[]}"));
        var rules=new FieldAccess.Rules(Set.of("z","a"),Set.of("a"));
        assertEquals(rules,codec.decode(codec.encode(rules)));
        assertEquals("{\"readable\":[\"a\",\"z\"],\"writable\":[\"a\"]}",codec.encode(rules));
    }
    @Test void wildcardDuplicateUnknownAndMissingMembersReject(){
        for(String json:new String[]{"{}","{\"readable\":[\"*\"],\"writable\":[]}","{\"readable\":[\"a\",\"a\"],\"writable\":[]}","{\"readable\":[],\"writable\":[],\"all\":true}"})
            assertThrows(IllegalArgumentException.class,()->codec.decode(json));
    }
}
