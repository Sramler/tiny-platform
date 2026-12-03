package com.tiny.platform.infrastructure.scheduling.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import com.tiny.platform.scheduling.starter.SshJobHandlerFactory;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 任务执行器注册表，负责管理和发现 TaskExecutor 实例。
 */
@Component
@ConditionalOnProperty(prefix = "tiny.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class TaskExecutorRegistry {

    private static final Logger logger = LoggerFactory.getLogger(TaskExecutorRegistry.class);

    private final Map<String, TaskExecutorService.TaskExecutor> executorsByName = new ConcurrentHashMap<>();
    private final Map<String, TaskExecutorService.TaskExecutor> executorsByClass = new ConcurrentHashMap<>();

    public TaskExecutorRegistry(ApplicationContext applicationContext) {
        Map<String, TaskExecutorService.TaskExecutor> beans = applicationContext.getBeansOfType(TaskExecutorService.TaskExecutor.class);
        beans.forEach((name, executor) -> {
            executorsByName.put(name, executor);
            executorsByClass.put(executor.getClass().getName(), executor);
            logger.info("注册任务执行器: name={}, class={}", name, executor.getClass().getName());
        });
        applicationContext.getBeansOfType(JobHandler.class).forEach((beanName, handler) -> {
            if (handler.capabilities().mode()==JobHandler.Mode.SHELL && handler.allowedScopes().contains("*")) {
                throw new IllegalArgumentException("Shell JobHandler must explicitly whitelist runtime scopes");
            }
            String id = handler.capabilities().mode().name().toLowerCase(java.util.Locale.ROOT) + ":" + beanName;
            if (executorsByName.putIfAbsent(id, new ManagedExecutor(handler)) != null) {
                throw new IllegalStateException("Duplicate JobHandler identifier: " + id);
            }
        });
        applicationContext.getBeansOfType(SshJobHandlerFactory.class).values().forEach(factory ->
                factory.handlers().forEach((id, handler) -> {
                    if (executorsByName.putIfAbsent(id, new ManagedExecutor(handler)) != null)
                        throw new IllegalStateException("Duplicate SSH JobHandler identifier: " + id);
                }));
    }

    public record ManagedExecutor(JobHandler handler) implements TaskExecutorService.TaskExecutor {
        public boolean allows(Long tenantId) {
            return handler.allowedScopes().contains("*") || handler.allowedScopes().contains(tenantId == null ? "PLATFORM" : "TENANT:" + tenantId);
        }
    }

    public List<Map<String,Object>> descriptors(Long tenantId) {
        return getExecutorIdentifiers(tenantId).stream().map(id -> {
            var executor=executorsByName.get(id);
            var caps=executor instanceof ManagedExecutor managed ? managed.handler().capabilities()
                    : new JobHandler.Capabilities(JobHandler.Mode.BEAN,JobHandler.ResultMode.SYNC,false,false);
            return Map.<String,Object>of("id",id,"mode",caps.mode().name(),"resultMode",caps.resultMode().name(),
                    "queryable",caps.queryable(),"cancellable",caps.cancellable());
        }).toList();
    }

    /**
     * 返回当前已注册的执行器标识列表（bean 名称，排序），供前端下拉选择。
     */
    public List<String> getExecutorIdentifiers() {
        List<String> names = new ArrayList<>(executorsByName.keySet());
        names.sort(String::compareTo);
        return names;
    }

    public List<String> getExecutorIdentifiers(Long tenantId) {
        return getExecutorIdentifiers().stream().filter(name -> {
            var executor = executorsByName.get(name);
            if (executor instanceof ManagedExecutor managed) return managed.allows(tenantId);
            return true;
        }).toList();
    }

    public Optional<TaskExecutorService.TaskExecutor> find(String identifier) {
        if (identifier == null || identifier.isBlank()) {
            return Optional.empty();
        }
        TaskExecutorService.TaskExecutor byName = executorsByName.get(identifier);
        if (byName != null) {
            return Optional.of(byName);
        }
        TaskExecutorService.TaskExecutor byClass = executorsByClass.get(identifier);
        return Optional.ofNullable(byClass);
    }

    /** Deployment metadata for internal Worker discovery, never credentials or task parameters. */
    public Map<String, java.util.Set<String>> routingCapabilities() {
        Map<String, java.util.Set<String>> result = new java.util.HashMap<>();
        executorsByName.forEach((name, executor) -> result.put(name,
                executor instanceof ManagedExecutor managed ? managed.handler().allowedScopes() : java.util.Set.of("*")));
        executorsByClass.forEach((name, executor) -> result.put(name, java.util.Set.of("*")));
        return Map.copyOf(result);
    }
}
