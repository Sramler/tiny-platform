package com.tiny.platform.core.oauth.service.impl;
import com.tiny.platform.core.oauth.service.SecurityService;
import com.tiny.platform.core.oauth.config.MfaProperties;
import java.time.*;
import com.tiny.platform.core.oauth.security.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.service.UserAuthenticationMethodProfileService;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.security.core.context.SecurityContextHolder;
/** Read-only challenge state; never returns private material or writes authentication configuration. */
@Service
public final class SecurityServiceImpl implements SecurityService {
 private final UserAuthenticationMethodProfileService profiles;private final MfaProperties properties;private final Clock clock;private final ZoneId zone;
 public SecurityServiceImpl(UserAuthenticationMethodProfileService profiles,MfaProperties properties,@org.springframework.beans.factory.annotation.Qualifier("nativeCredentialClock") Clock clock,@org.springframework.beans.factory.annotation.Value("${tiny.pbac.stored-time-zone}") String zone){this.zone=ZoneId.of(zone);this.clock=Objects.requireNonNull(clock);this.profiles=Objects.requireNonNull(profiles);this.properties=Objects.requireNonNull(properties);}
 @Override public Map<String,Object> getSecurityStatus(User user){
  Objects.requireNonNull(user);var authentication=SecurityContextHolder.getContext().getAuthentication();var actor=Objects.requireNonNull(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.current(),"Original verified authentication required");
  String type=TenantContext.getActiveScopeType();Long tenant=TenantContext.getActiveTenantId();
  if(user.getId()==null||user.getId()!=actor.subjectId()||!Objects.equals(type,actor.scopeType())||!Objects.equals(tenant,actor.tenantId())||!("TENANT".equals(type)&&tenant!=null||"PLATFORM".equals(type)&&tenant==null))throw new org.springframework.security.access.AccessDeniedException("Exact authenticated native scope required");
  var selected=profiles.findEffectiveMethodProfile(user.getId(),type,tenant,"LOCAL","TOTP");
  boolean activated=selected.isPresent()&&(selected.get().storageRecord().getExpiresAt()==null||LocalDateTime.ofInstant(clock.instant(),zone).isBefore(selected.get().storageRecord().getExpiresAt()))&&selected.get().isMethodEnabled()&&Boolean.TRUE.equals(selected.get().storageRecord().getAuthenticationConfiguration().get("activated"));
  boolean completed=AuthenticationFactorAuthorities.hasFactor(authentication,MultiFactorAuthenticationToken.AuthenticationFactorType.TOTP);
  var result=new HashMap<String,Object>();result.put("activeTenantId",tenant);result.put("totpBound",selected.isPresent());result.put("totpActivated",activated);result.put("forceMfa",properties.isRequired());result.put("disableMfa",properties.isDisabled());result.put("requireTotp",!properties.isDisabled()&&(properties.isRequired()||activated)&&!completed);return Collections.unmodifiableMap(result);
 }
}
