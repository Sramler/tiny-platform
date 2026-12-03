package com.tiny.platform.infrastructure.scheduling.service;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
public class SchedulingClusterConfiguration {
    
    @Bean public PbacSchedulingExecutorQueries schedulingExecutorQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,TaskExecutorRegistry executors,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new PbacSchedulingExecutorQueries(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),record->audit.log("PBAC_DECISION",null,null,null,record.scope().kind().name(),record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.TENANT?Long.valueOf(record.scope().id()):null,"scheduling-executor",record.invocation().executionPoint(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),executors::descriptors);
    }
    
    @Bean public PbacSchedulingClusterQueries schedulingClusterQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,QuartzSchedulerService quartz,SchedulingClusterMonitor monitor,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new PbacSchedulingClusterQueries(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"scheduling-cluster",record.invocation().executionPoint(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),()->{
            var status=quartz.getClusterStatus();var result=new HashMap<String,Object>();
            result.put("schedulerName",status.getSchedulerName());result.put("schedulerInstanceId",status.getSchedulerInstanceId());result.put("isClustered",status.isClustered());result.put("isStarted",status.isStarted());result.put("isInStandbyMode",status.isInStandbyMode());result.put("numberOfJobsExecuted",status.getNumberOfJobsExecuted());result.put("schedulerStarted",status.getSchedulerStarted());result.put("clusterMode",status.isClustered()?"集群模式":"单机模式");result.put("status",status.isStarted()?(status.isInStandbyMode()?"待机":"运行中"):"已停止");
            result.putAll(monitor.snapshot(status.getSchedulerName()));return result;
        });
    }
}
