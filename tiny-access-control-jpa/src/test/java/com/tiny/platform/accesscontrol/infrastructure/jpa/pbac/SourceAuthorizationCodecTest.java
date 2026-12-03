package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import static org.junit.jupiter.api.Assertions.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

class SourceAuthorizationCodecTest {
    private final PolicyReleaseCodec codec=new PolicyReleaseCodec();
    @Test void activationDocumentRoundTripsRestrictionsSeparatelyFromEditableCondition(){
        var policy=new Policy("historical",new Scope(ScopeKind.PLATFORM,"platform"),"access:api-endpoint:view","api-endpoint",Effect.ALLOW,new Constant(true),Set.of("audit"));
        var proof=new SourceAuthorization("activation:52150",policy.scope(),policy.action(),policy.resourceType(),List.of(policy));
        var bytes=codec.encodeSourceAuthorization(proof);
        assertEquals(proof,codec.decodeSourceAuthorization(bytes));
        assertEquals(proof,GrantSourceConditions.authorization(new String(bytes,StandardCharsets.UTF_8)));
        assertThrows(RuntimeException.class,()->codec.decodeCondition(bytes));
        assertThrows(RuntimeException.class,()->codec.decodeSourceAuthorization(codec.encodeCondition(new Constant(true))));
    }
    @Test void malformedOrIncompleteActivationNeverFallsBackToUnconditional(){
        assertNull(GrantSourceConditions.authorization(null));
        for(var document:List.of("", "{}", "{\"id\":\"activation\"}", "{\"id\":\"activation\",\"allowPolicies\":[],\"active\":true}"))
            assertThrows(RuntimeException.class,()->GrantSourceConditions.authorization(document));
    }
    @Test void fieldRulesArePartOfTheSignedSourceDocument(){
        var scope=new Scope(ScopeKind.PLATFORM,"platform");
        var rules=new com.tiny.platform.accesscontrol.domain.pbac.FieldAccess.Rules(Set.of("name","email"),Set.of("name"));
        var proof=new SourceAuthorization("activation:1",scope,"system:user:update","user",List.of(),rules);
        var bytes=codec.encodeSourceAuthorization(proof);
        assertEquals(proof,codec.decodeSourceAuthorization(bytes));
        var other=new SourceAuthorization(proof.id(),scope,proof.action(),proof.resourceType(),List.of(),new com.tiny.platform.accesscontrol.domain.pbac.FieldAccess.Rules(Set.of("name"),Set.of()));
        assertFalse(java.util.Arrays.equals(bytes,codec.encodeSourceAuthorization(other)));
        String legacy="{\"id\":\"activation:1\",\"scope\":{\"kind\":\"PLATFORM\",\"id\":\"platform\"},\"action\":\"system:user:update\",\"resourceType\":\"user\",\"allowPolicies\":[]}";
        assertNull(codec.decodeSourceAuthorization(legacy.getBytes(StandardCharsets.UTF_8)).fieldRules());
    }
}
