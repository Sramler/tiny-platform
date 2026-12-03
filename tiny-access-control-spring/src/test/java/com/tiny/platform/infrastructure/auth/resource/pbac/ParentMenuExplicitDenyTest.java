package com.tiny.platform.infrastructure.auth.resource.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ParentMenuExplicitDenyTest {
    private final PolicyModel.Scope scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
    private final Instant now=Instant.parse("2026-10-16T00:00:00Z");
    private PolicyModel.Request request(Map<PolicyModel.Attribute,PolicyModel.Value> facts){return new PolicyModel.Request("12",scope,scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("menu.navigation.structural","menu.navigation.tree")).action()),("menu-navigation"),true,facts,now);}
    @Test void explicitParentDenyBlocksEvenWhenSelected(){var deny=new PolicyModel.Policy("deny-parent",scope,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("menu.navigation.structural","menu.navigation.tree")).action()),("menu-navigation"),PolicyModel.Effect.DENY,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text("1")),Set.of());var release=new PolicyRelease(1,List.of(deny),List.of());assertFalse(UiActionProjectionTransaction.menuDenyFree(request(Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text("1"))),release,now.plusSeconds(5)));assertTrue(UiActionProjectionTransaction.menuDenyFree(request(Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text("2"))),release,now.plusSeconds(5)));}
    @Test void missingDenyFactAndPlatformConstraintFailClosed(){var condition=new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text("1"));var constraint=new PolicyModel.PlatformConstraint("parent-constraint",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("menu.navigation.structural","menu.navigation.tree")).action()),("menu-navigation"),condition);assertFalse(UiActionProjectionTransaction.menuDenyFree(request(Map.of()),new PolicyRelease(1,List.of(),List.of(constraint)),now.plusSeconds(5)));}
}
