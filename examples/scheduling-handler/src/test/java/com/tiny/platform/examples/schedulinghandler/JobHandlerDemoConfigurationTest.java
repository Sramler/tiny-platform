package com.tiny.platform.examples.schedulinghandler;

import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertEquals;

class JobHandlerDemoConfigurationTest {
    @Test void ordinaryDevStartupDoesNotRegisterDemoEvenWhenPropertyWasSet() {
        assertDisabled(new String[]{"dev"}, true);
    }
    @Test void demoProfileRequiresExplicitEnableAndCannotRunWithProduction() {
        assertDisabled(new String[]{"dev", "job-handler-demo"}, false);
        assertDisabled(new String[]{"dev", "job-handler-demo", "prod"}, true);
        assertDisabled(new String[]{"dev", "job-handler-demo", "production"}, true);
    }
    private void assertDisabled(String[] profiles, boolean enabled) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles(profiles);
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of("tiny.scheduling.demo.enabled", enabled)));
            context.register(JobHandlerDemoConfiguration.class);
            context.refresh();
            assertEquals(0, context.getBeanNamesForType(JobHandler.class).length);
            assertEquals(0, context.getBeanNamesForType(JobHandlerDemoRuntime.class).length);
        }
    }
}
