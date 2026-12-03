package com.tiny.platform.infrastructure.scheduling.delegation;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.Clock;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
public class SchedulingDelegationConfiguration {
    @Bean public com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority scheduleRecoveryAuthority(DataSource source,org.springframework.transaction.PlatformTransactionManager manager,DelegationAuthority authority,SchedulingInstanceResourceResolver resources,@org.springframework.beans.factory.annotation.Value("${tiny.scheduling.workload-principal:}")String workload){return new JdbcScheduleRecoveryAuthority(source,manager,authority,resources,workload);}
    
    @Bean public SchedulingHandlerControlAuthorization schedulingHandlerControlAuthorization(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,DataSource source,org.springframework.beans.factory.ObjectProvider<DelegationAuthority> authority,org.springframework.beans.factory.ObjectProvider<SchedulingCoverCoordinator> cover){return new SchedulingHandlerControlAuthorization(new org.springframework.jdbc.core.JdbcTemplate(source),authority::getObject,cover::getObject,registry);}
    
    @Bean public SchedulingCoverCoordinator schedulingCoverCoordinator(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,DataSource source,SchedulingInstanceResourceResolver execution,org.springframework.beans.factory.ObjectProvider<DelegationAuthority> authority,org.springframework.beans.factory.ObjectProvider<com.tiny.platform.infrastructure.scheduling.service.HandlerControlService> controls,org.springframework.transaction.PlatformTransactionManager manager){return new SchedulingCoverCoordinator(source,execution,authority::getObject,controls,manager,registry);}
    @Bean public SchedulingInstanceAuthorization schedulingInstanceAuthorization(SchedulingDelegatedExecution execution,SchedulingInstanceResourceResolver resources,DataSource source,DelegationAuthority authority,@org.springframework.beans.factory.annotation.Value("${tiny.scheduling.workload-principal:}")String principal){return new SchedulingInstanceAuthorization(execution,resources,principal,source,authority);}
    @Bean public SchedulingExecutionLeaseStore schedulingExecutionLeaseStore(DataSource source){return new JdbcSchedulingExecutionLeaseStore(source,Clock.systemUTC());}
    @Bean public SchedulingInstanceResourceResolver schedulingInstanceResourceResolver(DataSource source,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){return new SchedulingInstanceResourceResolver(source,registry);}
    @Bean public SchedulingDelegatedExecution schedulingDelegatedExecution(DelegationAuthority authority,SchedulingExecutionLeaseStore leases){return new SchedulingDelegatedExecution(authority,leases);}
    @Bean public com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingRuntimeCommands schedulingRuntimeCommands(DataSource source,org.springframework.transaction.PlatformTransactionManager manager,com.tiny.platform.infrastructure.scheduling.service.SchedulingService service,com.tiny.platform.infrastructure.scheduling.repository.SchedulingTaskInstanceRepository instances,com.tiny.platform.infrastructure.scheduling.repository.SchedulingChainRunRepository runs,SchedulingInstanceResourceResolver resources,DelegationAuthority authority,@org.springframework.beans.factory.annotation.Value("${tiny.scheduling.workload-principal:}")String workload,tools.jackson.databind.ObjectMapper mapper){return new com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingRuntimeCommands(source,manager,service,instances,runs,resources,authority,workload,mapper);}
    
}
