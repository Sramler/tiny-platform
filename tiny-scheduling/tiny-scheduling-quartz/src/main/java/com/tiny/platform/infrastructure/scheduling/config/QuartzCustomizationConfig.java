package com.tiny.platform.infrastructure.scheduling.config;

import org.springframework.boot.quartz.autoconfigure.SchedulerFactoryBeanCustomizer;
import org.springframework.context.annotation.Bean;

/**
 * 自定义 Quartz 与 Spring Boot Starter 集成的补充配置。
 */
public class QuartzCustomizationConfig {

    @Bean
    public SchedulerFactoryBeanCustomizer schedulerContextCustomizer() {
        return factoryBean -> factoryBean.setApplicationContextSchedulerContextKey("applicationContext");
    }
}
