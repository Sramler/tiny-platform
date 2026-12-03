package com.tiny.platform.scheduling.starter;

import static org.assertj.core.api.Assertions.assertThat;

import com.tiny.platform.infrastructure.scheduling.config.QuartzCronRecoveryRunner;
import com.tiny.platform.infrastructure.scheduling.config.QuartzCustomizationConfig;
import com.tiny.platform.infrastructure.scheduling.job.ChainExecutionJob;
import com.tiny.platform.infrastructure.scheduling.service.ChainRunMonitorService;
import com.tiny.platform.infrastructure.scheduling.service.DependencyCheckerService;
import com.tiny.platform.infrastructure.scheduling.service.QuartzSchedulerService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.stereotype.Component;

class SchedulingAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SchedulingAutoConfiguration.class));

    @Test
    void backsOffWhenSchedulingIsDisabled() {
        contextRunner
                .withPropertyValues("tiny.scheduling.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(ChainRunMonitorService.class);
                    assertThat(context).doesNotHaveBean(DependencyCheckerService.class);
                    assertThat(context).doesNotHaveBean(QuartzSchedulerService.class);
                    assertThat(context).doesNotHaveBean(QuartzCronRecoveryRunner.class);
                });
    }

    @Test
    void runtimeTypesAreOwnedByAutoConfigurationInsteadOfHostComponentScan() {
        assertNotAComponent(ChainRunMonitorService.class);
        assertNotAComponent(DependencyCheckerService.class);
        assertNotAComponent(QuartzSchedulerService.class);
        assertNotAComponent(QuartzCronRecoveryRunner.class);
        assertNotAComponent(QuartzCustomizationConfig.class);
        assertNotAComponent(ChainExecutionJob.class);
    }

    private static void assertNotAComponent(Class<?> type) {
        assertThat(AnnotationUtils.findAnnotation(type, Component.class))
                .as("%s must only be registered by SchedulingAutoConfiguration", type.getSimpleName())
                .isNull();
    }
}
