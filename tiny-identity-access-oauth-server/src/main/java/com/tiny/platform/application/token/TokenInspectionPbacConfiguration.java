package com.tiny.platform.application.token;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
@Configuration(proxyBeanMethods=false)
public class TokenInspectionPbacConfiguration {
    
    @Bean public PbacTokenInspectionService pbacTokenInspectionService(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,JwtDecoder decoder,AuthorizationAuditService audit,ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness) {
        java.time.Duration age = freshness.sensitiveTotp();
        return new PbacTokenInspectionService(source,manager,releases,registry,decoder,Clock.systemUTC(),ZoneId.of(zone),age,
            record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"token-inspection",((registry).requireExecutionPoints(Set.of("platform-token.inspect")).action()),
                mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()));
    }
}
