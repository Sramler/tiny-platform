package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.infrastructure.ExampleConfiguration;
import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import static org.junit.jupiter.api.Assertions.*;

class ExampleConfigurationTest {
    @Test void productionExceptionRequiresExplicitLocalAcceptanceCombination() {
        for (boolean enabled : new boolean[]{false, true}) {
            for (boolean acceptance : new boolean[]{false, true}) {
                for (boolean local : new boolean[]{false, true}) {
                    var profiles = new java.util.ArrayList<String>();
                    profiles.add("prod");
                    if (acceptance) profiles.add("scheduling-mysql-acceptance");
                    if (local) profiles.add("standard-extend");
                    try (var context = context(enabled, profiles.toArray(String[]::new))) {
                        assertEquals(enabled && acceptance && local, !context.getBeansOfType(JobHandler.class).isEmpty(), profiles.toString());
                    }
                }
            }
        }
        try (var context = context(true, "prod", "production", "standard-extend", "scheduling-mysql-acceptance")) {
            assertTrue(context.getBeansOfType(JobHandler.class).isEmpty(), "production remains unconditionally excluded");
        }
    }
    @Test void disabledUnlessBothProfileAndSwitchEnabled() {
        try (var context = context(false, "scheduling-mysql-acceptance")) {
            assertTrue(context.getBeansOfType(JobHandler.class).isEmpty());
        }
        try (var context = context(true, "standard-extend")) {
            assertTrue(context.getBeansOfType(JobHandler.class).isEmpty());
        }
        try (var context = context(true, "scheduling-mysql-acceptance", "production")) {
            assertTrue(context.getBeansOfType(JobHandler.class).isEmpty());
        }
    }

    @Test void registersOnlyImplementedCombinationsWithoutRunningMigrationsOrFixtures() {
        // No MySQL is running here. Constructing adapters must not create business data or migrate a database.
        try (var context = context(true, "scheduling-mysql-acceptance")) {
            var handlers = context.getBeansOfType(JobHandler.class);
            assertEquals(java.util.Set.of("mysqlHttpPrepare", "mysqlGrpcIncrement", "mysqlGrpcFullPoll"), handlers.keySet());
            assertEquals(JobHandler.ResultMode.POLL, handlers.get("mysqlGrpcFullPoll").capabilities().resultMode());
            assertTrue(handlers.values().stream().noneMatch(h -> h.capabilities().cancellable()));
            assertTrue(handlers.values().stream().noneMatch(h -> h.capabilities().resultMode() == JobHandler.ResultMode.CALLBACK));
        }
    }

    private AnnotationConfigApplicationContext context(boolean enabled, String... profiles) {
        return contextWithCheckpoint(enabled,false,profiles);
    }
    @Test void checkpointModesAreExplicitAndUseControlContractWithoutDatabaseWrites() {
        try(var context=contextWithCheckpoint(true,true,"scheduling-mysql-acceptance")){
            for(var name:java.util.List.of("mysqlCheckpointHttp","mysqlCheckpointGrpc")){
                var handler=context.getBean(name,com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.class);
                assertEquals(JobHandler.ResultMode.SYNC,handler.capabilities().resultMode());
                assertTrue(handler.controlCapabilities().checkpointResumable());
                assertEquals(com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.TerminationMode.NONE,
                        handler.controlCapabilities().terminationMode());
            }
        }
        try(var context=contextWithCheckpoint(true,true,"scheduling-mysql-acceptance","production")){
            assertTrue(context.getBeansOfType(JobHandler.class).isEmpty());
        }
    }
    @Test void checkpointShellRequiresExplicitSwitchAndPinnedTarget() {
        var handler=com.tiny.platform.examples.mysql.infrastructure.CheckpointSshHandler.create(
                "127.0.0.1",2222,"exporter","SHA256:"+"a".repeat(43),
                com.tiny.platform.infrastructure.scheduling.executor.transport.SshJobExchange.Authentication.PASSWORD,
                null,()->"test-only");
        assertEquals(JobHandler.Mode.SHELL,handler.capabilities().mode());
        assertEquals(JobHandler.ResultMode.POLL,handler.capabilities().resultMode());
        assertEquals(java.util.Set.of("PLATFORM"),handler.allowedScopes());
        assertTrue(handler.controlCapabilities().checkpointPortable());
        assertEquals(com.tiny.platform.infrastructure.scheduling.service.JobControlHandler.TerminationMode.NONE,
                handler.controlCapabilities().terminationMode());
        assertThrows(IllegalArgumentException.class,()->com.tiny.platform.examples.mysql.infrastructure.CheckpointSshHandler.create(
                "127.0.0.1",2222,"exporter","bad",
                com.tiny.platform.infrastructure.scheduling.executor.transport.SshJobExchange.Authentication.PASSWORD,
                null,()->"test-only"));
    }
    private AnnotationConfigApplicationContext contextWithCheckpoint(boolean enabled,boolean checkpoint,String... profiles) {
        var context = new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles(profiles);
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                "tiny.scheduling.mysql-example.enabled", Boolean.toString(enabled),
                "tiny.scheduling.mysql-example.checkpoint-remote-enabled",Boolean.toString(checkpoint),
                "tiny.scheduling.mysql-example.checkpoint-secret",java.util.UUID.randomUUID().toString(),
                "tiny.scheduling.mysql-example.jdbc-url", "jdbc:mysql://127.0.0.1:1/tiny_scheduling_example",
                "tiny.scheduling.mysql-example.username", "example_runtime",
                "tiny.scheduling.mysql-example.password", java.util.UUID.randomUUID().toString(),
                "tiny.scheduling.mysql-example.service-secret", java.util.UUID.randomUUID().toString())));
        context.register(ExampleConfiguration.class);
        context.refresh();
        return context;
    }
}
