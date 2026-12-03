package com.tiny.platform.core.oauth.config;

import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.identityaccess.application.port.*;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import javax.sql.DataSource;
import java.time.*;
import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.SecurityContextRepository;

/** Explicit production provider composition. Missing material, policy, lifetime or repository is a startup failure. */
@Configuration(proxyBeanMethods=false)
public class NativeCredentialAuthenticationConfiguration {
    @Bean("nativeCredentialClock") public Clock nativeCredentialClock(){return Clock.systemUTC();}
    @Bean public CredentialRealmVerifier credentialRealmVerifier(DataSource source,PasswordEncoder encoder,LoginProtectionProperties protection,@Qualifier("nativeCredentialClock") Clock clock,@Value("${tiny.pbac.stored-time-zone}") String zone){return new JdbcCredentialRealmVerifier(source,clock,ZoneId.of(zone),encoder::matches,protection.getMaxFailedAttempts(),Duration.ofMinutes(protection.getLockMinutes()));}
    @Bean public CredentialTotpVerifier credentialTotpVerifier(DataSource source,TotpService totp,MfaProperties properties,@Qualifier("nativeCredentialClock") Clock clock,@Value("${tiny.pbac.stored-time-zone}") String zone){return new JdbcCredentialTotpVerifier(source,clock,ZoneId.of(zone),totp::verify,properties.getTotpMaxFailedAttempts(),Duration.ofMinutes(properties.getTotpFailureWindowMinutes()),Duration.ofMinutes(properties.getTotpLockMinutes()));}
    @Bean public CredentialAuthenticationAcceptance credentialAuthenticationAcceptance(DataSource source,@Qualifier("nativeCredentialClock") Clock clock,@Value("${tiny.pbac.stored-time-zone}") String zone){return new JdbcCredentialAuthenticationAcceptance(source,clock,ZoneId.of(zone));}
    @Bean public MultiAuthenticationProvider multiAuthenticationProvider(AuthUserResolutionService users,UserDetailsService details,CredentialRealmVerifier password,CredentialTotpVerifier totp,CredentialAuthenticationAcceptance admission,LoginFailurePolicy failurePolicy,UserRepository userRepository,@Qualifier("nativeCredentialClock") Clock clock,@Value("${security.authentication.absolute-lifetime}") Duration lifetime){return new MultiAuthenticationProvider(users,details,password,totp,admission,failurePolicy,userRepository,clock,lifetime);}
    @Bean public MultiFactorAuthenticationSessionManager multiFactorAuthenticationSessionManager(UserDetailsService users,SecurityContextRepository repository,CredentialAuthenticationAcceptance admission,CredentialTotpVerifier totp){return new MultiFactorAuthenticationSessionManager(users,repository,admission,totp);}
}
