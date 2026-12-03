package com.tiny.platform.application.dict.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.dict.pbac.PbacPlatformDictionaryService;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
@Configuration(proxyBeanMethods=false)
public class PlatformDictionaryPbacConfiguration {
    
    @Bean public PbacPlatformDictionaryService pbacPlatformDictionaryService(DataSource source,DictionaryProjectionPool projection,PlatformTransactionManager manager,JdbcPolicyReleaseStore releases,
            OperationRegistry registry,AuthorizationAuditService audit,ObjectMapper mapper,
            @Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness) {
        java.time.Duration age = freshness.sensitiveTotp();
        return new PbacPlatformDictionaryService(source,projection.source(),manager,releases,registry,Clock.systemUTC(),ZoneId.of(zone),age,mapper,
            record->audit.log("PBAC_DECISION",null,null,null,"PLATFORM",null,"platform-dictionary",registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
                mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason()),
            (action,epoch,before,after)->audit.logPlatformDictionaryMutation(action,mapper.writeValueAsString(Map.of("epoch",epoch,"before",before,"after",after))));
    }
}
