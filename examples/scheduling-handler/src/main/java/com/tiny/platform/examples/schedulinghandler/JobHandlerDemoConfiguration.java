package com.tiny.platform.examples.schedulinghandler;

import com.tiny.platform.infrastructure.scheduling.service.JobHandler;
import com.tiny.platform.infrastructure.scheduling.service.JobResultCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.ObjectMapper;

/** Never loaded by a normal dev/production startup. No public platform API is added. */
@Configuration(proxyBeanMethods = false)
@Profile("dev & job-handler-demo & !prod & !production")
@ConditionalOnProperty(name = "tiny.scheduling.demo.enabled", havingValue = "true")
public class JobHandlerDemoConfiguration {
    @Bean(destroyMethod = "close")
    JobHandlerDemoRuntime jobHandlerDemoRuntime(ObjectMapper mapper, ObjectProvider<JobResultCallback> callback) throws Exception {
        return new JobHandlerDemoRuntime(mapper, (id, attempt, tenant, token, result) ->
                callback.getObject().callback(id, attempt, tenant, token, result));
    }
    @Bean JobHandler demoBeanSync(JobHandlerDemoRuntime r) { return r.handler(JobHandler.Mode.BEAN, false); }
    @Bean JobHandler demoBeanAsync(JobHandlerDemoRuntime r) { return r.handler(JobHandler.Mode.BEAN, true); }
    @Bean JobHandler demoShellSync(JobHandlerDemoRuntime r) { return r.handler(JobHandler.Mode.SHELL, false); }
    @Bean JobHandler demoShellAsync(JobHandlerDemoRuntime r) { return r.handler(JobHandler.Mode.SHELL, true); }
    @Bean JobHandler demoHttpSync(JobHandlerDemoRuntime r) { return r.handler(JobHandler.Mode.HTTP, false); }
    @Bean JobHandler demoHttpAsync(JobHandlerDemoRuntime r) { return r.handler(JobHandler.Mode.HTTP, true); }
    @Bean JobHandler demoGrpcSync(JobHandlerDemoRuntime r) { return r.handler(JobHandler.Mode.GRPC, false); }
    @Bean JobHandler demoGrpcAsync(JobHandlerDemoRuntime r) { return r.handler(JobHandler.Mode.GRPC, true); }
}
