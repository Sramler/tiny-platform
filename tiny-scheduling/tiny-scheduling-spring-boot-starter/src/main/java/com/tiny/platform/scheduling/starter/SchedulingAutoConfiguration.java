package com.tiny.platform.scheduling.starter;

import com.tiny.platform.infrastructure.scheduling.config.QuartzCronRecoveryRunner;
import com.tiny.platform.infrastructure.scheduling.config.QuartzCustomizationConfig;
import com.tiny.platform.infrastructure.scheduling.config.SchedulingWorkerConfig;
import com.tiny.platform.infrastructure.scheduling.model.SchedulingChain;
import com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainRepository;
import com.tiny.platform.infrastructure.scheduling.service.ChainRunMonitorService;
import com.tiny.platform.infrastructure.scheduling.service.DependencyCheckerService;
import com.tiny.platform.infrastructure.scheduling.service.QuartzSchedulerService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.ObjectProvider;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

/**
 * Embedded scheduling runtime. OAuth/tenant/security concerns are deliberately supplied by the host;
 * persistence, CHAIN convergence and Quartz lifecycle belong to this starter.
 */
@AutoConfiguration(afterName = "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration")
@ConditionalOnClass(SchedulingChain.class)
@ConditionalOnBean(EntityManagerFactory.class)
@ConditionalOnProperty(prefix = "tiny.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
@EntityScan(basePackageClasses = SchedulingChain.class)
@EnableJpaRepositories(basePackageClasses = SchedulingChainRepository.class)
@EnableConfigurationProperties(SshJobProperties.class)
@Import({
        DependencyCheckerService.class,
        ChainRunMonitorService.class,
        QuartzSchedulerService.class,
        QuartzCustomizationConfig.class,
        QuartzCronRecoveryRunner.class,
        SchedulingWorkerConfig.class
})
public class SchedulingAutoConfiguration {
    @Bean
    SshJobHandlerFactory sshJobHandlerFactory(SshJobProperties properties,
            ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        return new SshJobHandlerFactory(properties, tracer, propagator);
    }
}
