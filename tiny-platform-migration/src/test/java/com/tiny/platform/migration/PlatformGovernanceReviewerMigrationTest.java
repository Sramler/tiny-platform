package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlatformGovernanceReviewerMigrationTest {
    Map<Attribute,Value> facts() {return new HashMap<>(Map.of(
        (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new Text("900"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")),new Text("901"),
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")),new Text("99999"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")),new Text("GRANT"),
        (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("RECENT"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),new Flag(true),
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")),new Flag(true)));}
    Outcome decide(Map<Attribute,Value> facts,boolean granted) {
        var scope=new Scope(ScopeKind.PLATFORM,"platform");var now=Instant.now();
        var condition=PlatformGovernanceReviewerMigration.condition("platform:role:approval:approve");
        var grant=new Grant("g","a","900",scope,"platform:role:approval:approve","role",condition,now.minusSeconds(1),now.plusSeconds(60));
        var policy=new Policy("p",scope,"platform:role:approval:approve","role",Effect.ALLOW,condition,Set.of());
        return new PolicyDecisionPoint().evaluate(new Request("900",scope,scope,"platform:role:approval:approve","role",true,facts,now),granted?List.of(grant):List.of(),List.of(policy),List.of(),Set.of()).outcome();
    }
    @Test void futureTargetNeedsNoNamedPair() {assertEquals(Outcome.ALLOW,decide(facts(),true));}
    @Test void selfApprovalAndSelfBenefitDenied() {for(var a:List.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")))){var f=facts();f.put(a,new Text("900"));assertNotEquals(Outcome.ALLOW,decide(f,true));}}
    @Test void recencyIsResourceConfigurationWhileRevokedSourceStillDenies() {var f=facts();f.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("STALE"));assertEquals(Outcome.ALLOW,decide(f,true));f.remove((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")));assertEquals(Outcome.ALLOW,decide(f,true));assertNotEquals(Outcome.ALLOW,decide(facts(),false));}
    @Test void inactiveGrantDeniedButRevocationPermitted() {var f=facts();f.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")),new Flag(false));assertNotEquals(Outcome.ALLOW,decide(f,true));f.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")),new Text("REVOKE"));assertEquals(Outcome.ALLOW,decide(f,true));}
}
