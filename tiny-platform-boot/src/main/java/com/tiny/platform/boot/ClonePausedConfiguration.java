package com.tiny.platform.boot;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.config.TaskManagementConfigUtils;
import org.springframework.core.env.Environment;

/** Isolated database clone: suppress all annotation-driven background polling. */
@Configuration(proxyBeanMethods = false)
@Profile("clone-paused")
public class ClonePausedConfiguration {
    @Bean
    static BeanFactoryPostProcessor disableCloneScheduledCallbacks(Environment environment) {
        return factory -> {
            if (environment.getProperty("camunda.bpm.job-execution.enabled", Boolean.class, true)
                    || environment.getProperty("spring.quartz.auto-startup", Boolean.class, true)) {
                throw new IllegalStateException("clone-paused requires Camunda and Quartz automatic execution disabled");
            }
            if (!(factory instanceof BeanDefinitionRegistry registry)) {
                throw new IllegalStateException("Cannot safely disable clone scheduled callbacks");
            }
            String name = TaskManagementConfigUtils.SCHEDULED_ANNOTATION_PROCESSOR_BEAN_NAME;
            if (registry.containsBeanDefinition(name)) {
                registry.removeBeanDefinition(name);
            }
        };
    }
}
