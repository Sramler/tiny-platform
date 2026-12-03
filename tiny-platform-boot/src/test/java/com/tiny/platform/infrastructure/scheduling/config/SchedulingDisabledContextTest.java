package com.tiny.platform.infrastructure.scheduling.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.tiny.platform.infrastructure.scheduling.controller.SchedulingController;
import com.tiny.platform.infrastructure.scheduling.service.JsonSchemaValidationService;
import com.tiny.platform.infrastructure.scheduling.service.SchedulingService;
import com.tiny.platform.infrastructure.scheduling.service.TaskExecutorRegistry;
import com.tiny.platform.infrastructure.scheduling.service.TaskExecutorService;
import com.tiny.platform.infrastructure.scheduling.service.TaskWorkerService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SchedulingDisabledContextTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(
                    SchedulingWorkerConfig.class,
                    SchedulingController.class,
                    JsonSchemaValidationService.class,
                    SchedulingService.class,
                    TaskExecutorRegistry.class,
                    TaskExecutorService.class,
                    TaskWorkerService.class);

    @Test
    void disablesTheCompleteOauthHostAdapterWithoutResolvingRuntimeDependencies() {
        contextRunner
                .withPropertyValues("tiny.scheduling.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(SchedulingController.class);
                    assertThat(context).doesNotHaveBean(SchedulingService.class);
                    assertThat(context).doesNotHaveBean(TaskWorkerService.class);
                    assertThat(context).doesNotHaveBean(TaskExecutorService.class);
                    assertThat(context).doesNotHaveBean(TaskExecutorRegistry.class);
                });
    }
}
