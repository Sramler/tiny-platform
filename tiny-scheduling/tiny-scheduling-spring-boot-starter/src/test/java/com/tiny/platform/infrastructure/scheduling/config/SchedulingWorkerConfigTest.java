package com.tiny.platform.infrastructure.scheduling.config;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskDecorator;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class SchedulingWorkerConfigTest {

    @Test
    void registersWorkerExecutorsOnlyWhenSchedulingEnabled() {
        var runner = new ApplicationContextRunner()
                .withUserConfiguration(SchedulingWorkerConfig.class, IdentityDecorator.class)
                .withPropertyValues("scheduling.worker.pool.core-size=1",
                        "scheduling.worker.pool.max-size=1",
                        "scheduling.worker.pool.queue-capacity=8",
                        "scheduling.worker.dispatch.pool-size=1");
        runner.run(context -> {
            assertThat(context).hasBean("schedulingTaskExecutor");
            assertThat(context).hasBean("schedulingDispatchExecutor");
            assertThat(context).hasBean("handlerResultScheduler");
            assertThat(context).hasBean("handlerControlScheduler");
        });
        runner.withPropertyValues("tiny.scheduling.enabled=false").run(context -> {
            assertThat(context).doesNotHaveBean("schedulingTaskExecutor");
            assertThat(context).doesNotHaveBean("schedulingDispatchExecutor");
        });
    }

    @Configuration(proxyBeanMethods = false)
    static class IdentityDecorator {
        @Bean("contextPropagatingTaskDecorator")
        TaskDecorator taskDecorator() { return runnable -> runnable; }
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void schedulingTaskExecutorShouldPropagateAndRestoreTenantContext() throws Exception {
        SchedulingWorkerConfig config = new SchedulingWorkerConfig();
        ReflectionTestUtils.setField(config, "coreSize", 1);
        ReflectionTestUtils.setField(config, "maxSize", 1);
        ReflectionTestUtils.setField(config, "queueCapacity", 8);
        ReflectionTestUtils.setField(config, "dispatchPoolSize", 1);

        TaskDecorator decorator = runnable -> runnable;
        ExecutorService executor = config.schedulingTaskExecutor(decorator);
        try {
            TenantContext.setActiveTenantId(88L);
            TenantContext.setTenantSource("request");
            AtomicLong childTenantId = new AtomicLong(-1L);
            AtomicReference<String> childSource = new AtomicReference<>();
            CountDownLatch latch = new CountDownLatch(1);

            executor.execute(() -> {
                childTenantId.set(TenantContext.getActiveTenantId());
                childSource.set(TenantContext.getTenantSource());
                latch.countDown();
            });

            assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(childTenantId.get()).isEqualTo(88L);
            assertThat(childSource.get()).isEqualTo("request");
            assertThat(TenantContext.getActiveTenantId()).isEqualTo(88L);
            assertThat(TenantContext.getTenantSource()).isEqualTo("request");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void schedulingDispatchExecutorShouldRestorePreviousThreadTenantContext() throws Exception {
        SchedulingWorkerConfig config = new SchedulingWorkerConfig();
        ReflectionTestUtils.setField(config, "coreSize", 1);
        ReflectionTestUtils.setField(config, "maxSize", 1);
        ReflectionTestUtils.setField(config, "queueCapacity", 8);
        ReflectionTestUtils.setField(config, "dispatchPoolSize", 1);

        ExecutorService executor = config.schedulingDispatchExecutor(runnable -> runnable);
        try {
            TenantContext.setActiveTenantId(99L);
            TenantContext.setTenantSource("dispatch");
            AtomicLong childTenantId = new AtomicLong(-1L);
            CountDownLatch latch = new CountDownLatch(1);

            executor.execute(() -> {
                childTenantId.set(TenantContext.getActiveTenantId());
                latch.countDown();
            });

            assertThat(latch.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(childTenantId.get()).isEqualTo(99L);
            assertThat(TenantContext.getActiveTenantId()).isEqualTo(99L);
            assertThat(TenantContext.getTenantSource()).isEqualTo("dispatch");
        } finally {
            executor.shutdownNow();
        }
    }
}
