package com.tiny.platform.core.oauth.security.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods=false)
public class DelegationAuthorityConfiguration {
    @Bean public AuthorizationSourceProofReader authorizationSourceProofReader(DataSource source,@Value("${tiny.pbac.stored-time-zone}")String zone){
        return new JdbcAuthorizationSourceProofReader(source,ZoneId.of(zone));
    }
    @Bean public WorkloadCredentialAuthenticator workloadCredentialAuthenticator(Environment environment){
        var credentials=new HashMap<String,String>();
        for(String principal:List.of("scheduling-worker","camunda-engine","export-worker","numbering-publication-worker","demo-generator")){
            String value=environment.getProperty("tiny.pbac.workloads."+principal+".credential");
            if(value!=null && !value.isBlank())credentials.put(principal,value);
        }
        return new WorkloadCredentialAuthenticator(credentials);
    }
    @Bean public DelegationAuthority.CurrentAuthority delegationCurrentAuthority(DataSource source,AuthorizationSourceProofReader proofs,
            TokenSecurityStateService tokens,JdbcPolicyReleaseStore releases,OperationRegistry registry,
            List<DelegationResourceResolver> resolvers,WorkloadCredentialAuthenticator workloads,ObjectMapper mapper,
            AuthorizationAuditService audit,@org.springframework.beans.factory.annotation.Qualifier("nativeCredentialClock")Clock clock,@Value("${tiny.pbac.stored-time-zone}")String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        return new JdbcDelegationCurrentAuthority(freshness,source,proofs,tokens,releases,registry,resolvers,workloads,mapper,clock,ZoneId.of(zone),records->{
            byte[] payload=mapper.writeValueAsBytes(records);
            if(payload.length>4*1024*1024)throw new org.springframework.security.access.AccessDeniedException("Delegation audit budget exceeded");
            var first=records.getFirst();var last=records.getLast();boolean platform=first.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;
            Long tenant=platform?null:Long.valueOf(first.scope().id());
            audit.log("PBAC_DECISION",tenant,null,null,platform?"PLATFORM":"TENANT",tenant,"durable-delegation",first.invocation().executionPoint(),new String(payload,java.nio.charset.StandardCharsets.UTF_8),last.decision().outcome().name(),last.decision().reason());
        });
    }
    @Bean public DelegationAuthority delegationAuthority(DataSource source,DelegationAuthority.CurrentAuthority current,@org.springframework.beans.factory.annotation.Qualifier("nativeCredentialClock")Clock clock,@Value("${tiny.pbac.stored-time-zone}")String zone){
        return new JdbcDelegationAuthority(source,current,clock,ZoneId.of(zone));
    }
}
