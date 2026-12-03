package com.tiny.platform.application.idempotent.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
@Configuration(proxyBeanMethods=false)
public class IdempotentConsolePbacConfiguration {
    
    @Bean
    @ConditionalOnExpression("${tiny.idempotent.enabled:true} and '${tiny.idempotent.store:database}' == 'database'")
    public PbacIdempotentConsole pbacIdempotentConsole(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness) {
        java.time.Duration age = freshness.sensitiveTotp();
        return new PbacIdempotentConsole(source,manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),age,
            record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"idempotent-console",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),
            mutation->audit.logIdempotentConsoleMutation(mutation.action(),mapper.writeValueAsString(mutation)));
    }
}
