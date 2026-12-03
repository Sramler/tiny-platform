package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoleBasedPresentationPolicyMigrationTest {
    private Policy policy(String id,String action,Effect effect,Condition condition) {
        return new Policy(id,new Scope(ScopeKind.PLATFORM,"platform"),action,"platform-user",effect,condition,Set.of());
    }
    @Test void removesOnlyLegacySubjectWrapperPreservingResourceCondition() {
        var resource=new Equal(new Attribute(Namespace.RESOURCE,"status"),new Text("ACTIVE"));
        var wrapper=new All(List.of(new Any(List.of(new Equal(new Attribute(Namespace.SUBJECT,"id"),new Text("123")))),resource));
        var before=policy("human-finite-source-1","platform:user:read",Effect.ALLOW,wrapper);
        var after=RoleBasedPresentationPolicyMigration.convert(before);
        assertEquals(resource,after.condition());assertEquals(before.id(),after.id());assertEquals(before.scope(),after.scope());
    }
    @Test void preservesDenyAndUnrelatedPolicies() {
        var deny=policy("human-finite-source-1","platform:user:read",Effect.DENY,new Constant(true));
        assertSame(deny,RoleBasedPresentationPolicyMigration.convert(deny));
        var other=policy("human-finite-source-2","platform:user:create",Effect.ALLOW,new Constant(true));
        assertSame(other,RoleBasedPresentationPolicyMigration.convert(other));
    }
    @Test void refusesUnreviewedLegacyShape() {
        var changed=policy("human-finite-source-1","platform:user:read",Effect.ALLOW,new Constant(true));
        assertThrows(IllegalStateException.class,()->RoleBasedPresentationPolicyMigration.convert(changed));
        var wrongSubject=new All(List.of(new Any(List.of(new Equal(new Attribute(Namespace.SUBJECT,"name"),new Text("admin")))),new Constant(true)));
        assertThrows(IllegalStateException.class,()->RoleBasedPresentationPolicyMigration.convert(policy("human-finite-source-1","platform:user:read",Effect.ALLOW,wrongSubject)));
    }
}
