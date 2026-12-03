package com.tiny.platform.infrastructure.auth.user.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.config.MfaProperties;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import org.springframework.beans.factory.annotation.*;
import org.springframework.context.annotation.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.time.*;
import java.util.*;
import java.util.function.*;
/** Explicit native command composition; all mutation receipts/audit/invalidation share the owned transaction. */
@Configuration(proxyBeanMethods=false)
public class NativeIdentityPbacConfiguration {
 
 
 @Bean public NativeIdentityCommands nativeIdentityCommands(DataSource ds,PlatformTransactionManager tx,JdbcPolicyReleaseStore policies,OperationRegistry registry,@Qualifier("nativeCredentialClock") Clock clock,PasswordEncoder passwords,AuthorizationAuditService audit,TokenSecurityStateService tokens,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}") String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness){
        java.time.Duration recent = freshness.sensitiveTotp();
  return new JdbcNativeIdentityCommands(ds,tx,policies,registry,clock,ZoneId.of(zone),recent,passwords::encode,passwords::matches,decisions(audit,mapper,registry),m->audit.logNativeIdentityMutation(m.actor(),"profile.update",mapper.writeValueAsString(m)),m->audit.logNativeIdentityMutation(m.actor(),m.action(),mapper.writeValueAsString(m)),m->audit.logNativeIdentityMutation(m.actor(),"global.definition",mapper.writeValueAsString(m)),m->audit.logNativeIdentityMutation(m.actor(),m.tenant()==null?((registry).requireExecutionPoints(Set.of("identity.platform.provision")).action()):((registry).requireExecutionPoints(Set.of("identity.tenant.provision")).action()),mapper.writeValueAsString(m)),m->invalidate(tokens,m),(target,actor)->tokens.revokeAllUserTokens(target,"NATIVE_GLOBAL_IDENTITY_CHANGED",actor));
 }
 @Bean public NativeTotpCommands nativeTotpCommands(DataSource ds,PlatformTransactionManager tx,JdbcPolicyReleaseStore policies,OperationRegistry registry,@Qualifier("nativeCredentialClock") Clock clock,TotpService totp,MfaProperties throttle,AuthorizationAuditService audit,TokenSecurityStateService tokens,ObjectMapper mapper,@Value("${tiny.pbac.stored-time-zone}") String zone,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,@Value("${security.authentication.totp-enrollment-lifetime}") Duration enrollmentLifetime){
        java.time.Duration recent = freshness.sensitiveTotp();
  var random=new java.security.SecureRandom();Supplier<String> secret=()->{byte[] bytes=new byte[20];random.nextBytes(bytes);String alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";StringBuilder value=new StringBuilder(32);int bits=0,buffer=0;for(byte b:bytes){buffer=(buffer<<8)|(b&255);bits+=8;while(bits>=5){bits-=5;value.append(alphabet.charAt((buffer>>>bits)&31));}}return value.toString();};
  return new JdbcNativeTotpCommands(ds,tx,policies,registry,clock,ZoneId.of(zone),recent,enrollmentLifetime,throttle.getTotpMaxFailedAttempts(),Duration.ofMinutes(throttle.getTotpFailureWindowMinutes()),Duration.ofMinutes(throttle.getTotpLockMinutes()),secret,totp::verify,decisions(audit,mapper,registry),m->audit.logNativeIdentityMutation(m.actor(),m.action(),mapper.writeValueAsString(m)),m->invalidate(tokens,m));
 }
 private static Consumer<List<PbacExecutionService.AuditRecord>> decisions(AuthorizationAuditService audit,ObjectMapper mapper,OperationRegistry registry){return records->{for(var record:records){Long tenant=record.scope().kind()==PolicyModel.ScopeKind.TENANT?Long.valueOf(record.scope().id()):null;audit.log("PBAC_DECISION",tenant,null,null,record.scope().kind().name(),tenant,("native-identity"),registry.requireExecutionPoint(record.invocation().executionPoint()).action(),mapper.writeValueAsString(record),record.decision().outcome().name(),record.decision().reason());}};}
 private static void invalidate(TokenSecurityStateService tokens,JdbcNativeIdentityCommands.CredentialInvalidation event){if(!event.realmKey().equals("GLOBAL"))throw new IllegalStateException("Account credential required");tokens.revokeAllUserTokens(event.target(),"NATIVE_CREDENTIAL_CHANGED",event.actor());}
}
