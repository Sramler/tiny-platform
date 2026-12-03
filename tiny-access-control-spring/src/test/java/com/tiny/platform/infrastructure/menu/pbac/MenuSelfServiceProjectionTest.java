package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.application.pbac.AccountBaselineSnapshot;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcAccountBaselineStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MenuSelfServiceProjectionTest {
    private static final Instant NOW=Instant.parse("2026-11-01T00:00:00Z");
    private static final String ACTION="fixture:self:read",OTHER="fixture:business:read";
    private static final Attribute OWNER=new Attribute(Namespace.RESOURCE,"owner");
    enum Scenario { ENABLED, DISABLED, DENY, PLATFORM_CONSTRAINT, CONDITIONAL, OTHER_ACTION }
    @AfterEach void clear() { TransactionSynchronizationManager.clear(); }
    @ParameterizedTest @EnumSource(Scenario.class)
    void tenantProjectionUsesConfiguredBaselineWithoutGrantingUnrelatedActions(Scenario scenario) { check(ScopeKind.TENANT,scenario); }
    @ParameterizedTest @EnumSource(Scenario.class)
    void platformProjectionUsesConfiguredBaselineWithoutGrantingUnrelatedActions(Scenario scenario) { check(ScopeKind.PLATFORM,scenario); }
    private void check(ScopeKind kind,Scenario scenario) {
        var registry=new OperationRegistry(List.of(
            new OperationRegistry.Operation(ACTION,"self-resource",Set.of("fixture.self.read"),new AttributeSchema(Map.of(OWNER,AttributeSchema.Type.TEXT))),
            new OperationRegistry.Operation(OTHER,"business-resource",Set.of("fixture.business.read"),new AttributeSchema(Map.of()))));
        var scope=new Scope(kind,kind==ScopeKind.PLATFORM?"platform":"1");
        var policies=scenario==Scenario.DENY?List.of(new Policy("deny",scope,ACTION,"self-resource",Effect.DENY,new Constant(true),Set.of())):List.<Policy>of();
        var constraints=scenario==Scenario.PLATFORM_CONSTRAINT?List.of(new PlatformConstraint("ban",ACTION,"self-resource",new Constant(true))):List.<PlatformConstraint>of();
        var release=new PolicyRelease(17,policies,constraints);
        Condition condition=scenario==Scenario.CONDITIONAL?new Equal(OWNER,new Text("1")):new Constant(true);
        var baseline=new AccountBaselineSnapshot("SELF_SERVICE",kind,1,"a".repeat(64),scenario!=Scenario.DISABLED,
            List.of(new AccountBaselineSnapshot.Rule(ACTION,"self-resource",condition)));
        var store=mock(JdbcAccountBaselineStore.class);when(store.read("SELF_SERVICE",kind)).thenReturn(baseline);
        var jdbc=mock(JdbcTemplate.class);var transaction=mock(MenuTransaction.class,CALLS_REAL_METHODS);
        for(var e:Map.<String,Object>of("jdbc",jdbc,"registry",registry,"baselines",store,
            "clock",Clock.fixed(NOW,ZoneOffset.UTC),"zone",ZoneOffset.UTC,
            "platformProjectionReader",mock(JdbcCurrentPlatformRoleGrantReader.class),
            "tenantProjectionReader",mock(JdbcCurrentTenantRoleGrantReader.class)).entrySet())ReflectionTestUtils.setField(transaction,e.getKey(),e.getValue());
        var context=new MenuTransaction.Context(1,kind==ScopeKind.PLATFORM?null:1L,"navigation","read",release,
            release.compile(registry,Set.of()),scope,List.of(),Map.of(),NOW.plusSeconds(5),registry);
        TransactionSynchronizationManager.initSynchronization();TransactionSynchronizationManager.setActualTransactionActive(true);
        var action=scenario==Scenario.OTHER_ACTION?OTHER:ACTION;
        var sources=transaction.navigationSources(context,Set.of(action));
        var operation=registry.requireAction(action);
        var request=new Request("1",scope,scope,action,operation.resourceType(),true,Map.of(),NOW);
        var state=new NavigationDependencyProjection().assess(request,sources.grants(),sources.bundle().candidates(request),sources.bundle().platformConstraints());
        var expected=switch(scenario) {
            case ENABLED -> NavigationDependencyProjection.State.PRESENT;
            case DISABLED,OTHER_ACTION -> NavigationDependencyProjection.State.NO_SOURCE;
            case DENY,PLATFORM_CONSTRAINT -> NavigationDependencyProjection.State.POLICY_DENIED;
            case CONDITIONAL -> NavigationDependencyProjection.State.CONDITIONAL;
        };
        assertEquals(expected,state);
        if (scenario == Scenario.DISABLED || scenario == Scenario.OTHER_ACTION)
            assertSame(context.bundle(), sources.bundle());
        assertEquals(NOW.plusSeconds(5),sources.validUntil());
        assertTrue(mockingDetails(jdbc).getInvocations().stream().noneMatch(i->i.getMethod().getName().equals("update")));
    }
}
