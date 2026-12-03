package com.tiny.platform.accesscontrol.spring.pbac;
import com.tiny.platform.accesscontrol.application.pbac.TrustedRiskFactsPort;
import com.tiny.platform.identityaccess.application.port.OriginalCredentialTransactionFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence;
import javax.sql.DataSource;import java.time.*;
import org.springframework.context.annotation.*;import org.springframework.beans.factory.annotation.Value;
/** Native original-authentication provider is a mandatory production capability; device providers are not registered. */
@Configuration(proxyBeanMethods=false)
public class TrustedRiskPbacConfiguration {
 @Bean OriginalCredentialTransactionFence trustedRiskOriginalCredentialFence(DataSource source,@Value("${tiny.pbac.stored-time-zone}") String storedZone){return new JdbcOriginalCredentialTransactionFence(source,Clock.systemUTC(),ZoneId.of(storedZone));}
 @Bean NativeOperationVerification operationVerification(DataSource source,org.springframework.transaction.PlatformTransactionManager manager,org.springframework.beans.factory.ObjectProvider<com.tiny.platform.identityaccess.application.port.CredentialRealmVerifier> password,org.springframework.beans.factory.ObjectProvider<com.tiny.platform.identityaccess.application.port.CredentialTotpVerifier> totp,OriginalCredentialTransactionFence fence,@Value("${tiny.pbac.stored-time-zone}") String zone){return new NativeOperationVerification(source,manager,password::getIfAvailable,totp::getIfAvailable,fence,Clock.systemUTC(),ZoneId.of(zone));}
 @Bean TrustedRiskFactsPort trustedOriginalAuthenticationRiskFacts(OriginalCredentialTransactionFence originalFence,com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy freshness,NativeOperationVerification verification){return new NativeOriginalAuthenticationRiskProvider(freshness,originalFence,Clock.systemUTC()).withOperationVerification(verification);}
}
