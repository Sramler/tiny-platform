package com.tiny.platform.infrastructure.auth.user.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.NativeAvatarCommands;
import com.tiny.platform.tenantmanagement.application.TenantQuotaPolicy;
import com.tiny.platform.tenantmanagement.application.port.TenantStorageUsageContributor;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.*;import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.*;
import org.springframework.context.annotation.*;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
@Configuration(proxyBeanMethods=false)
public class NativeAvatarPbacConfiguration {
 
 @Bean public TenantStorageUsageContributor nativeAvatarStorageUsage(DataSource source){return new NativeAvatarStorageUsageContributor(source);}
 @Bean(destroyMethod="close") public NativeAvatarCommands nativeAvatarCommands(DataSource source,PlatformTransactionManager tx,JdbcPolicyReleaseStore policies,OperationRegistry registry,@Qualifier("nativeCredentialClock") Clock clock,AuthorizationAuditService audit,ObjectMapper mapper,TenantQuotaPolicy quota,@Value("${tiny.pbac.stored-time-zone}") String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,com.tiny.platform.accesscontrol.spring.pbac.NativeOperationVerification verification){
        java.time.Duration recent = freshness.sensitiveTotp();
  return new JdbcNativeAvatarCommands(freshness,source,tx,policies,registry,clock,ZoneId.of(zone),recent,
   records->{for(var r:records){Long tenant=r.scope().kind()==PolicyModel.ScopeKind.TENANT?Long.valueOf(r.scope().id()):null;audit.log("PBAC_DECISION",tenant,null,null,r.scope().kind().name(),tenant,"native-avatar",registry.requireExecutionPoint(r.invocation().executionPoint()).action(),mapper.writeValueAsString(r),r.decision().outcome().name(),r.decision().reason());}},
   m->audit.logNativeAvatarMutation(m.actor(),m.action(),mapper.writeValueAsString(Map.of("commandId",m.commandId().toString(),"scopeType",m.scopeType(),"scopeId",Objects.toString(m.tenant(),"PLATFORM"),"userId",m.after().userId(),"beforeRevision",m.before().revision(),"afterRevision",m.after().revision(),"payloadSha256",m.payloadHash(),"present",m.after().present(),"contentSha256",Objects.toString(m.after().contentSha256(),"ABSENT")))),
   (tenant,additional)->quota.assertStorageQuotaAvailable(tenant,additional,"scoped-avatar-upload"),verification);
 }
}
