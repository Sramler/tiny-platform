package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

class FieldAuthorizationMigrationTest {
    private final Scope scope=new Scope(ScopeKind.PLATFORM,"platform");
    private final String action="platform:demo:usage:update";
    private final FieldAccess.Capabilities fields=new FieldAccess.Capabilities(Set.of("productCode","productName"),Set.of("productName"));

    @Test void successorPreservesOriginalSubjectObjectAndObligationsWithoutRewritingReceipt(){
        var condition=new All(List.of(new Equal(new Attribute(Namespace.SUBJECT,"id"),new Text("1481")),
            new Equal(new Attribute(Namespace.RESOURCE,"productCode"),new Text("test-only"))));
        var policy=new Policy("existing",scope,action,"native-demo-usage-row",Effect.ALLOW,condition,Set.of("audit"));
        var original=new SourceAuthorization("old",scope,action,"native-demo-usage-row",List.of(policy));
        var next=FieldAuthorizationMigration.successor(original,"new",action,fields);
        assertEquals(original.scope(),next.scope());assertEquals(original.allowPolicies(),next.allowPolicies());
        assertEquals(new FieldAccess.Rules(fields.readable(),fields.writable()),next.fieldRules());
        assertNull(original.fieldRules());assertEquals("old",original.id());
    }
    @Test void mismatchOrRepeatedConversionRefusesInsteadOfReplacingRules(){
        var original=new SourceAuthorization("old",scope,action,"native-demo-usage-row",List.of());
        var next=FieldAuthorizationMigration.successor(original,"new",action,fields);
        assertThrows(IllegalStateException.class,()->FieldAuthorizationMigration.successor(next,"another",action,fields));
        assertThrows(IllegalStateException.class,()->FieldAuthorizationMigration.successor(original,"new","another:action",fields));
        assertThrows(IllegalStateException.class,()->FieldAuthorizationMigration.successor(original,"old",action,fields));
    }
    @Test void onlyReviewedMigrationIdsMaySelectFrozenInputs(){
        var migration=new FieldAuthorizationMigration();
        assertDoesNotThrow(()->migration.setMigrationId("495-explicit-field-authorization"));
        assertDoesNotThrow(()->migration.setMigrationId("496-create-field-authorization"));
        assertThrows(IllegalArgumentException.class,()->migration.setMigrationId("497-arbitrary"));
    }
    @Test void createConversionPreservesScopeAndDoesNotGrantRead(){
        String create="platform:demo:usage:create";
        var original=new SourceAuthorization("old-create",scope,create,"native-demo-usage-row",List.of());
        var next=FieldAuthorizationMigration.successor(original,"new-create",create,new FieldAccess.Capabilities(Set.of(),Set.of("productCode")));
        assertTrue(next.fieldRules().readable().isEmpty());
        assertEquals(Set.of("productCode"),next.fieldRules().writable());
        assertEquals(original.allowPolicies(),next.allowPolicies());
    }
}
