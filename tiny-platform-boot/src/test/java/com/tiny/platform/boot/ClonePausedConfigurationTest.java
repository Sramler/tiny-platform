package com.tiny.platform.boot;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.config.TaskManagementConfigUtils;
import static org.junit.jupiter.api.Assertions.*;
import org.springframework.core.env.MapPropertySource;
import java.util.Map;

class ClonePausedConfigurationTest {
    @Configuration @EnableScheduling
    static class SchedulingConfig {}

    @Test void disablesOnlyExplicitCloneProfile() {
        for (boolean paused : new boolean[] {false, true}) {
            try (var context = new AnnotationConfigApplicationContext()) {
                if (paused) context.getEnvironment().setActiveProfiles("clone-paused");
                context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("pause", Map.of(
                        "camunda.bpm.job-execution.enabled", false, "spring.quartz.auto-startup", false)));
                context.register(SchedulingConfig.class, ClonePausedConfiguration.class);
                context.refresh();
                assertEquals(!paused, context.containsBean(
                        TaskManagementConfigUtils.SCHEDULED_ANNOTATION_PROCESSOR_BEAN_NAME));
            }
        }
    }
    @Test void refusesUnsafeOverrides() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles("clone-paused");
            context.register(SchedulingConfig.class, ClonePausedConfiguration.class);
            assertThrows(IllegalStateException.class, context::refresh);
        }
    }
}
