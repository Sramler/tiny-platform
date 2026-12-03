package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Administration grants constrain the target role/action/range, not business use. */
class GrantAdministrationPolicyTest {
    final Instant now=Instant.parse("2026-10-21T00:00:00Z");
    final Scope platform=new Scope(ScopeKind.PLATFORM,"platform");
    Condition condition(String role,String action,boolean all) {
        return new All(List.of(new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new Text(role)),
            new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),new Text(action)),
            new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedUnrestricted")),new Flag(all)),
            new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("RECENT"))));
    }
    Decision decide(String role,String action,boolean all,String recency,Scope target,List<Grant> grants,List<Policy> policies) {
        var facts=Map.<Attribute,Value>of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new Text(role),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"permissionCode")),new Text(action),
            (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedUnrestricted")),new Flag(all),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text(recency));
        return new PolicyDecisionPoint().evaluate(new Request("1481",platform,target,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),
            ("permission-grant-condition"),true,facts,now),grants,policies,List.of(),Set.of());
    }
    Grant grant(String action,Condition condition) {return new Grant("g","s","1481",platform,action,("permission-grant-condition"),condition,now.minusSeconds(1),now.plusSeconds(60));}
    List<Policy> allow(){return List.of(new Policy("management",platform,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),("permission-grant-condition"),Effect.ALLOW,new Constant(true),Set.of()));}
    List<Grant> authority(){return List.of(grant(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),condition("1040","platform:identity:update",true)));}
    @Test void explicitAdministrativeAuthorityDoesNotRequireBusinessUseGrant() {
        assertEquals(Outcome.ALLOW,decide("1040","platform:identity:update",true,"RECENT",platform,authority(),allow()).outcome());
    }
    @Test void businessUseAloneCannotGrantPermissions() {
        assertNotEquals(Outcome.ALLOW,decide("1040","platform:identity:update",true,"RECENT",platform,List.of(grant("platform:identity:update",new Constant(true))),allow()).outcome());
    }
    @Test void roleActionRangeAuthenticationAndScopeRemainBounded() {
        assertNotEquals(Outcome.ALLOW,decide("1050","platform:identity:update",true,"RECENT",platform,authority(),allow()).outcome());
        assertNotEquals(Outcome.ALLOW,decide("1040","platform:identity:password:reset",true,"RECENT",platform,authority(),allow()).outcome());
        assertNotEquals(Outcome.ALLOW,decide("1040","platform:identity:update",false,"RECENT",platform,authority(),allow()).outcome());
        assertNotEquals(Outcome.ALLOW,decide("1040","platform:identity:update",true,"STALE",platform,authority(),allow()).outcome());
        assertNotEquals(Outcome.ALLOW,decide("1040","platform:identity:update",true,"RECENT",new Scope(ScopeKind.TENANT,"1"),authority(),allow()).outcome());
    }
    @Test void missingPolicyAndExplicitDenyStillReject() {
        assertNotEquals(Outcome.ALLOW,decide("1040","platform:identity:update",true,"RECENT",platform,authority(),List.of()).outcome());
        var policies=new ArrayList<>(allow());policies.add(new Policy("deny",platform,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("role.grant-condition.write")).action()),("permission-grant-condition"),Effect.DENY,new Constant(true),Set.of()));
        assertEquals(Outcome.DENY,decide("1040","platform:identity:update",true,"RECENT",platform,authority(),policies).outcome());
    }
}
