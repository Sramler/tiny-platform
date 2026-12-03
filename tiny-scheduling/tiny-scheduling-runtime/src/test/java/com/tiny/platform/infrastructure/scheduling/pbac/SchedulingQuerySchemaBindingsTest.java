package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SchedulingQuerySchemaBindingsTest {
    @Test void actualSixQueryFiltersBindTheirOwnReadableFactContracts() throws Exception {
        var registry = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var now = Instant.parse("2026-10-31T00:00:00Z");
        var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform");
        for (Class<?> type : List.of(JdbcSchedulingTaskQueries.class, JdbcSchedulingTaskTypeQueries.class,
                JdbcSchedulingChainQueries.class, JdbcSchedulingChainVersionQueries.class,
                JdbcSchedulingAuditQueries.class, JdbcSchedulingRuntimeQueries.class)) {
            var source = mock(DataSource.class);
            var instance = type.getConstructor(AuthenticationFreshnessPolicy.class, DataSource.class,
                    PlatformTransactionManager.class, JdbcPolicyReleaseStore.class, OperationRegistry.class,
                    Clock.class, ZoneId.class, Consumer.class).newInstance(AuthenticationFreshnessPolicy.defaults(),
                    source, mock(PlatformTransactionManager.class), mock(JdbcPolicyReleaseStore.class), registry,
                    Clock.fixed(now, ZoneOffset.UTC), ZoneOffset.UTC, (Consumer<List<PbacExecutionService.AuditRecord>>) ignored -> {});
            var contextType = Arrays.stream(type.getDeclaredClasses()).filter(c -> c.getSimpleName().equals("Context")).findFirst().orElseThrow();
            var components = contextType.getRecordComponents();
            var constructor = contextType.getDeclaredConstructor(Arrays.stream(components)
                    .map(java.lang.reflect.RecordComponent::getType).toArray(Class<?>[]::new));
            constructor.setAccessible(true);
            String verb = type == JdbcSchedulingRuntimeQueries.class ? "run:list" : "list";
            var release = new PolicyRelease(1, List.of(), List.of());
            var contextArguments = Arrays.stream(components).map(component -> switch (component.getName()) {
                case "actor" -> 1481L;
                case "tenant" -> null;
                case "platform" -> true;
                case "scope" -> scope;
                case "verb" -> verb;
                case "release" -> release;
                case "bundle" -> release.compile(registry, Set.of());
                case "grants" -> List.of();
                case "observed" -> now;
                case "expires" -> now.plusSeconds(60);
                case "facts" -> Map.of(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT, "id"), new PolicyModel.Text("1481"));
                default -> throw new AssertionError("Unspecified query context fixture: " + component.getName());
            }).toArray();
            var context = constructor.newInstance(contextArguments);
            var filter = Arrays.stream(type.getDeclaredMethods()).filter(m -> m.getName().equals("filter"))
                    .min(Comparator.comparingInt(java.lang.reflect.Method::getParameterCount)).orElseThrow();
            filter.setAccessible(true);
            var arguments = new Object[filter.getParameterCount()];
            arguments[0] = context;
            if (type == JdbcSchedulingRuntimeQueries.class) arguments[1] = false;
            assertNotNull(assertDoesNotThrow(() -> filter.invoke(instance, arguments), type.getSimpleName()), type.getSimpleName());
            verifyNoInteractions(source);
        }
    }
}
