package com.tiny.platform.infrastructure.export.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods=false)
public class ExportTaskQueryConfiguration {
    
    @Bean public ExportTaskQueries exportTaskQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new JdbcExportTaskQueries(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),records->{
            var first=records.getFirst();var last=records.getLast();boolean platform=first.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;
            Long tenant=platform?null:Long.valueOf(first.scope().id());
            audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,"export-task-query",first.invocation().executionPoint(),mapper.writeValueAsString(records),last.decision().outcome().name(),last.decision().reason());
        });
    }
}
