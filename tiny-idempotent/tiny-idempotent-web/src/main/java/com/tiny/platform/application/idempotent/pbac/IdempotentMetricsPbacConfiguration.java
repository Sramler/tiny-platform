package com.tiny.platform.application.idempotent.pbac;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.idempotent.metrics.IdempotentMetricsService;
import java.time.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
@Configuration(proxyBeanMethods=false)
public class IdempotentMetricsPbacConfiguration {
    
    @Bean public PbacIdempotentMetricsQueries pbacIdempotentMetricsQueries(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,IdempotentMetricsService metrics,AuthorizationAuditService audit,ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness) {
        java.time.Duration age = freshness.sensitiveTotp();
        return new PbacIdempotentMetricsQueries(source,manager,releases,registry,metrics,Clock.systemUTC(),ZoneId.of(zone),age,
            record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"idempotent-metrics",((registry).requireExecutionPoints(Set.of("idempotent-metrics.mq","idempotent-metrics.summary","idempotent-metrics.top-scopes")).action()),
                mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()));
    }
}
