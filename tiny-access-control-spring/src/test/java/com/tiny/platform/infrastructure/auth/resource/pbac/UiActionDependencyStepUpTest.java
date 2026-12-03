package com.tiny.platform.infrastructure.auth.resource.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;

import com.tiny.platform.accesscontrol.domain.pbac.NavigationDependencyProjection;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyDecisionPoint;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UiActionDependencyStepUpTest {
    private final Scope scope=new Scope(ScopeKind.PLATFORM,"platform");
    private final Instant now=Instant.parse("2026-10-20T08:00:00Z");
    private final Map<Attribute,Value> current=Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new Text("1481"),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("STALE"));
    private Grant source(Condition condition){return new Grant("grant","source","1481",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.platform.provision")).action()),("native-identity"),condition,now.minusSeconds(60),now.plusSeconds(60));}
    private Policy allow(){return new Policy("allow",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.platform.provision")).action()),("native-identity"),Effect.ALLOW,new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("RECENT")),Set.of());}
    private Request request(Map<Attribute,Value> facts){return new Request("1481",scope,scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.platform.provision")).action()),("native-identity"),true,facts,now);}
    private NavigationDependencyProjection.State hint(List<Grant> grants,List<Policy> policies){return new NavigationDependencyProjection().assess(request(PbacUiActionNavigation.dependencyFacts(current)),grants,policies,List.of());}

    @Test void staleStepUpKeepsConditionalEntryButActualCommandStillRequiresRecentAuthentication(){
        var grants=List.of(source(new Constant(true)));var policies=List.of(allow());
        assertEquals(NavigationDependencyProjection.State.CONDITIONAL,hint(grants,policies));
        assertNotEquals(Outcome.ALLOW,new PolicyDecisionPoint().evaluate(request(current),grants,policies,List.of(),Set.of()).outcome());
        var recent=new HashMap<>(current);recent.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("RECENT"));
        assertEquals(Outcome.ALLOW,new PolicyDecisionPoint().evaluate(request(recent),grants,policies,List.of(),Set.of()).outcome());
        assertEquals(new Text("STALE"),current.get((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency"))));
        assertEquals(new Text("1481"),PbacUiActionNavigation.dependencyFacts(current).get((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"))));
    }
    @Test void revokedSourceStillSuppressesEntry(){
        assertEquals(NavigationDependencyProjection.State.NO_SOURCE,hint(List.of(source(new Constant(false))),List.of(allow())));
        assertEquals(NavigationDependencyProjection.State.NO_SOURCE,hint(List.of(),List.of(allow())));
    }
    @Test void explicitBusinessDenialStillSuppressesEntry(){
        var deny=new Policy("deny",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.platform.provision")).action()),("native-identity"),Effect.DENY,new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new Text("1481")),Set.of());
        assertEquals(NavigationDependencyProjection.State.POLICY_DENIED,hint(List.of(source(new Constant(true))),List.of(allow(),deny)));
    }
}
