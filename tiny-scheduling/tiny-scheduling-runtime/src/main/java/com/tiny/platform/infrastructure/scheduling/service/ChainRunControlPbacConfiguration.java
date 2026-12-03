package com.tiny.platform.infrastructure.scheduling.service;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
@Configuration(proxyBeanMethods=false)
@ConditionalOnProperty(prefix="tiny.scheduling",name="enabled",havingValue="true",matchIfMissing=true)
public class ChainRunControlPbacConfiguration {
    
    @Bean public JdbcChainRunControlOperations chainRunControlOperations(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new JdbcChainRunControlOperations(freshness,source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),record->{boolean platform=record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;Long tenant=platform?null:Long.valueOf(record.scope().id());audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,"scheduling-run-control",record.invocation().executionPoint(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason());},mutation->audit.logChainRunControlMutation(mutation.tenantId(),mutation.actorId(),mutation.action(),mapper.writeValueAsString(mutation),mutation.replay()));
    }
}
