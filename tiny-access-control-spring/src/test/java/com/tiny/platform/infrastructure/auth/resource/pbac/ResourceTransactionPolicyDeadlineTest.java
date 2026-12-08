package com.tiny.platform.infrastructure.auth.resource.pbac;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.RecentAuthenticationFacts;
import java.lang.reflect.InvocationTargetException;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Exercises the actual private owned-context factories without opening a database transaction. */
class ResourceTransactionPolicyDeadlineTest {
    private static final Instant NOW = Instant.parse("2026-10-30T01:00:00Z");
    private static final Duration AGE = Duration.ofMinutes(5);
    private static final PolicyModel.Scope SCOPE = new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, "11");

    enum Owner {
        MENU("com.tiny.platform.infrastructure.menu.pbac.MenuTransaction", ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("menu.carrier.api-dependents","menu.carrier.batch-delete","menu.carrier.check-name","menu.carrier.check-url","menu.carrier.create","menu.carrier.delete","menu.carrier.edit-read","menu.carrier.list","menu.carrier.parent","menu.carrier.sort","menu.carrier.tree-all","menu.carrier.update","menu.requirement.change","menu.requirement.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
                ((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(switch(String.valueOf(("carrier")) + "|" + String.valueOf(("update"))){case "navigation|read" -> Set.of("menu.navigation.structural","menu.navigation.tree"); case "requirement|change" -> Set.of("menu.requirement.change"); case "requirement|read" -> Set.of("menu.requirement.read"); case "carrier|read" -> Set.of("menu.carrier.api-dependents","menu.carrier.check-name","menu.carrier.check-url","menu.carrier.list","menu.carrier.parent","menu.carrier.tree-all"); case "carrier|delete" -> Set.of("menu.carrier.batch-delete","menu.carrier.delete"); case "carrier|update" -> Set.of("menu.carrier.sort","menu.carrier.update"); case "carrier|create" -> Set.of("menu.carrier.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action()), (switch(("carrier")){case "requirement"->"menu-requirement";case "carrier"->"menu";case "navigation"->("menu-navigation");default->throw new IllegalArgumentException("Unknown menu operation kind");}), (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency"))),
        CARRIER(CarrierTransaction.class.getName(), ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("api-endpoint.batch-delete","api-endpoint.create","api-endpoint.delete","api-endpoint.edit","api-endpoint.edit-read","api-endpoint.list","api-endpoint.requirements.change","api-endpoint.requirements.view","api-endpoint.view","ui-action.batch-delete","ui-action.create","ui-action.delete","ui-action.edit","ui-action.edit-read","ui-action.list","ui-action.requirements.change","ui-action.requirements.view","ui-action.view")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
                com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT.action(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),"edit"), com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT.resource(false), (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency"))),
        UI_PROJECTION(UiActionProjectionTransaction.class.getName(), ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("ui-action.navigation.read")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()),
                ((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("ui-action.navigation.read")).action()), ("ui-action-navigation"), (new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")));
        final String className, action, resource;
        final OperationRegistry registry;
        final PolicyModel.Attribute totp;
        Owner(String className, OperationRegistry registry, String action, String resource, PolicyModel.Attribute totp) {
            this.className=className;this.registry=registry;this.action=action;this.resource=resource;this.totp=totp;
        }
    }

    @ParameterizedTest @EnumSource(Owner.class)
    void unreferencedRecentTotpDoesNotShortenSourceDeadline(Owner owner) {
        var time = new TestClock();
        assertThatCode(() -> current(owner, time, false, NOW.plusSeconds(10), context -> {
            assertThat(deadline(context)).isEqualTo(NOW.plusSeconds(10));
            time.now.set(NOW.plusSeconds(1)); // Exact TOTP expiry, before any source expiry.
            return null;
        }, false)).doesNotThrowAnyException();
    }

    @ParameterizedTest @EnumSource(Owner.class)
    void applicableTotpConditionRetainsItsExactExpiryBoundary(Owner owner) {
        var time = new TestClock();
        assertThatThrownBy(() -> current(owner, time, true, NOW.plusSeconds(10), context -> {
            assertThat(deadline(context)).isEqualTo(NOW.plusSeconds(1));
            time.now.set(NOW.plusSeconds(1));
            return null;
        }, false)).isInstanceOf(AccessDeniedException.class).hasMessageContaining("expired");
    }

    @ParameterizedTest @EnumSource(Owner.class)
    void sourceExpiryStillRejectsEvenWithoutAnAuthenticationCondition(Owner owner) {
        var time = new TestClock();
        assertThatThrownBy(() -> current(owner, time, false, NOW.plusSeconds(10), context -> {
            time.now.set(NOW.plusSeconds(10));
            return null;
        }, false)).isInstanceOf(AccessDeniedException.class).hasMessageContaining("expired");
    }

    @ParameterizedTest @EnumSource(Owner.class)
    void applicableTotpExpiryIsAlsoCheckedAtCommitAfterTheCallbackReturns(Owner owner) {
        var time = new TestClock();
        assertThatThrownBy(() -> current(owner, time, true, NOW.plusSeconds(10), context -> null, true))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("expired");
    }

    private static Object current(Owner owner, TestClock time, boolean policyUsesTotp, Instant sourceUntil,
                                  Function<Object,Object> callback, boolean expireBeforeCommit) throws Exception {
        PolicyModel.Condition condition = policyUsesTotp
                ? new PolicyModel.Equal(owner.totp, new PolicyModel.Text("RECENT")) : new PolicyModel.Constant(true);
        var policy = new PolicyModel.Policy("reviewed-allow", SCOPE, owner.action, owner.resource,
                PolicyModel.Effect.ALLOW, condition, Set.of());
        var release = new PolicyRelease(1, List.of(policy), List.of());
        var bundle = release.compile(owner.registry, Set.of());
        var grant = new PolicyModel.Grant("grant", "source", "7", SCOPE, owner.action, owner.resource,
                new PolicyModel.Constant(true), NOW.minusSeconds(1), sourceUntil);
        var auth = mock(Authentication.class);
        var type = Class.forName(owner.className);
        var constructor = type.getDeclaredConstructor(DataSource.class, PlatformTransactionManager.class,
                JdbcPolicyReleaseStore.class, OperationRegistry.class, Clock.class, ZoneId.class,
                Duration.class, Consumer.class);
        constructor.setAccessible(true);
        var transaction = constructor.newInstance(mock(DataSource.class), mock(PlatformTransactionManager.class),
                mock(JdbcPolicyReleaseStore.class), owner.registry, time, ZoneOffset.UTC, AGE,
                (Consumer<Object>) ignored -> {});
        var factory = switch (owner) {
            case MENU -> type.getDeclaredMethod("current", long.class, Long.class, String.class, String.class,
                    Authentication.class, PolicyRelease.class, PolicyBundle.class, PolicyModel.Scope.class,
                    List.class, Instant.class, Function.class);
            case CARRIER -> type.getDeclaredMethod("current", long.class, Long.class, CarrierKind.class,
                    boolean.class, String.class, Authentication.class, PolicyRelease.class, PolicyBundle.class,
                    PolicyModel.Scope.class, List.class, Instant.class, Function.class);
            case UI_PROJECTION -> type.getDeclaredMethod("current", long.class, Long.class, String.class, String.class,
                    Authentication.class, PolicyRelease.class, PolicyModel.Scope.class, List.class,
                    Instant.class, Function.class);
        };
        factory.setAccessible(true);
        var arguments = new ArrayList<Object>(List.of(7L, 11L));
        if(owner == Owner.CARRIER) arguments.addAll(List.of(CarrierKind.API_ENDPOINT, false, "edit"));
        else arguments.addAll(List.of(owner == Owner.MENU ? "carrier" : "navigation", owner == Owner.MENU ? "update" : "read"));
        arguments.add(auth);arguments.add(release);
        if(owner != Owner.UI_PROJECTION)arguments.add(bundle);
        arguments.add(SCOPE);arguments.add(List.of(grant));arguments.add(sourceUntil);arguments.add(callback);
        TransactionSynchronizationManager.initSynchronization();
        try (var facts = mockStatic(RecentAuthenticationFacts.class)) {
            facts.when(() -> RecentAuthenticationFacts.evaluate(any(), any(), any(), any()))
                    .thenReturn(new RecentAuthenticationFacts.Evidence(RecentAuthenticationFacts.State.RECENT,
                            NOW.minusSeconds(299), NOW.plusSeconds(1)));
            Object result;
            try {result = factory.invoke(transaction, arguments.toArray());}
            catch (InvocationTargetException rejected) {
                if(rejected.getCause() instanceof RuntimeException failure)throw failure;
                if(rejected.getCause() instanceof Error failure)throw failure;
                throw rejected;
            }
            if(expireBeforeCommit)time.now.set(NOW.plusSeconds(1));
            TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.beforeCommit(false));
            return result;
        } finally {TransactionSynchronizationManager.clearSynchronization();}
    }
    private static Instant deadline(Object context) {
        try {var method=context.getClass().getDeclaredMethod("until");method.setAccessible(true);return (Instant)method.invoke(context);}
        catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
    }
    private static final class TestClock extends Clock {
        final AtomicReference<Instant> now = new AtomicReference<>(NOW);
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return this;}
        @Override public Instant instant(){return now.get();}
    }
}
