package com.tiny.platform.infrastructure.scheduling.config;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.task.TaskDecorator;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** 调度 Worker 线程池：保留租户与链路上下文传播，由宿主提供 TaskDecorator。 */
@Configuration
@ConditionalOnProperty(prefix = "tiny.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingWorkerConfig {
    @Bean(name="taskScheduler")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean(name="taskScheduler")
    public org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler defaultTaskScheduler() {
        var scheduler = new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("scheduling-");
        return scheduler;
    }
    @Bean(name="handlerResultScheduler")
    public org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler handlerResultScheduler() {
        var scheduler = new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);
        scheduler.setThreadNamePrefix("handler-result-");
        return scheduler;
    }
    /** 控制与结果轮询、业务线程池隔离，避免同步长任务占满线程后无法暂停。 */
    @Bean(name="handlerControlScheduler")
    public org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler handlerControlScheduler() {
        var scheduler=new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
        scheduler.setPoolSize(2);scheduler.setThreadNamePrefix("handler-control-");return scheduler;
    }

    @Value("${scheduling.worker.pool.core-size:4}")
    private int coreSize;

    @Value("${scheduling.worker.pool.max-size:16}")
    private int maxSize;

    @Value("${scheduling.worker.pool.queue-capacity:200}")
    private int queueCapacity;

    @Value("${scheduling.worker.dispatch.pool-size:4}")
    private int dispatchPoolSize;

    /** 恢复业务段独立限流，不使用 CallerRuns，防止阻塞控制协调线程。 */
    @Bean(name="handlerResumeExecutor",destroyMethod="shutdown")
    public ExecutorService handlerResumeExecutor() {
        return new ThreadPoolExecutor(2,4,60,TimeUnit.SECONDS,new LinkedBlockingQueue<>(32),r->{
            Thread thread=new Thread(r,"handler-resume");thread.setDaemon(true);return thread;
        },new ThreadPoolExecutor.AbortPolicy());
    }

    @Bean(name = "schedulingTaskExecutor")
    public ExecutorService schedulingTaskExecutor(
            @Qualifier("contextPropagatingTaskDecorator") TaskDecorator contextPropagatingTaskDecorator) {
        return createTenantAwareExecutor(
                "scheduling-worker-",
                coreSize,
                maxSize,
                queueCapacity,
                contextPropagatingTaskDecorator);
    }

    @Bean(name = "schedulingDispatchExecutor")
    public ExecutorService schedulingDispatchExecutor(
            @Qualifier("contextPropagatingTaskDecorator") TaskDecorator contextPropagatingTaskDecorator) {
        return createTenantAwareExecutor(
                "scheduling-dispatch-",
                dispatchPoolSize,
                dispatchPoolSize,
                queueCapacity,
                contextPropagatingTaskDecorator);
    }

    private ExecutorService createTenantAwareExecutor(
            String threadNamePrefix,
            int corePoolSize,
            int maximumPoolSize,
            int taskQueueCapacity,
            TaskDecorator contextPropagatingTaskDecorator) {
        TaskDecorator tenantAwareTaskDecorator = command -> {
            Long capturedTenantId = TenantContext.getActiveTenantId();
            String capturedTenantSource = TenantContext.getTenantSource();
            Runnable contextDecorated = contextPropagatingTaskDecorator.decorate(command);
            return () -> {
                Long previousTenantId = TenantContext.getActiveTenantId();
                String previousTenantSource = TenantContext.getTenantSource();
                try {
                    TenantContext.clear();
                    if (capturedTenantId != null) {
                        TenantContext.setActiveTenantId(capturedTenantId);
                    }
                    if (capturedTenantSource != null) {
                        TenantContext.setTenantSource(capturedTenantSource);
                    }
                    contextDecorated.run();
                } finally {
                    TenantContext.clear();
                    if (previousTenantId != null) {
                        TenantContext.setActiveTenantId(previousTenantId);
                    }
                    if (previousTenantSource != null) {
                        TenantContext.setTenantSource(previousTenantSource);
                    }
                }
            };
        };
        AtomicInteger counter = new AtomicInteger(0);
        return new ThreadPoolExecutor(
                corePoolSize,
                maximumPoolSize,
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(taskQueueCapacity),
                r -> {
                    Thread t = new Thread(r, threadNamePrefix + counter.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.CallerRunsPolicy()) {
            @Override
            public void execute(Runnable command) {
                super.execute(tenantAwareTaskDecorator.decorate(command));
            }
        };
    }
}
