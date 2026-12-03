package com.tiny.platform.boot.pbac;
import com.tiny.platform.infrastructure.auth.resource.pbac.CarrierHttpBindingOwnership;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import org.springframework.context.ApplicationContext;
import org.springframework.security.access.AccessDeniedException;
import java.util.*;
/** Called inside the formal App's existing original-proof, typed-actor exact-scope loop. No fake mappings. */
public final class ActualCarrierOwnershipAssertions {
 private ActualCarrierOwnershipAssertions(){}
 public static Map<String,Object> verify(ApplicationContext context){
  String scope=TenantContext.getActiveScopeType();
  if(!Set.of("TENANT","PLATFORM").contains(scope)||VerifiedCredentialContext.current()==null)
   throw new IllegalStateException("Existing original request scope required");
  var owner=context.getBean(CarrierHttpBindingOwnership.class);
  owner.requireBusinessBinding("GET","/sys/roles",scope);
  owner.requireBusinessBinding("GET","TENANT".equals(scope)?"/sys/export/tasks/{taskId}":"/platform/export/tasks/{taskId}",scope);
  if("TENANT".equals(scope))owner.requireBusinessBinding("GET","/sys/users/{userId}/profile",scope);
  rejected(()->owner.requireBusinessBinding("POST","/sys/users/current/active-scope",scope));
  rejected(()->owner.requireBusinessBinding("POST","/sys/users/current/active-scope/reauthenticate",scope));
  rejected(()->owner.requireBusinessBinding("GET","/pbac-unknown-business-route",scope));
  rejected(()->owner.requireBusinessBinding("GET","/sys/roles","TENANT".equals(scope)?"PLATFORM":"TENANT"));
  if("TENANT".equals(scope))rejected(()->owner.requireBusinessBinding("GET","/platform/tenant-baselines",scope));
  return Map.of("scopeType",scope,"actualBean",owner.getClass().getName(),"legitimateNativeMapping","GET /sys/roles",
   "protocolRejected",true,"unknownRejected",true,"wrongScopeRejected",true,
   "evidenceLevel","ACTUAL_APP_MAPPING_AND_OFFICIAL_SCOPE_ADMISSION_NOT_BUSINESS_ALLOW");
 }
 private static void rejected(Runnable operation){try{operation.run();}catch(AccessDeniedException expected){return;}throw new AssertionError("Protected or unknown binding must reject");}
}
