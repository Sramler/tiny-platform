package com.tiny.platform.infrastructure.scheduling.pbac;
import java.time.Clock;
import java.util.*;
import java.util.function.Consumer;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
/** Publishing an enabled automatic schedule needs current root activation authority independently. */
final class SchedulingChainActivationAuthorization {
    private final OperationRegistry registry;
    private final Clock clock;
    private final Consumer<PbacExecutionService.AuditRecord> audit;
    SchedulingChainActivationAuthorization(OperationRegistry registry,Clock clock,Consumer<PbacExecutionService.AuditRecord> audit){this.registry=Objects.requireNonNull(registry);this.clock=Objects.requireNonNull(clock);this.audit=Objects.requireNonNull(audit);}
    void authorize(SchedulingChainGraphAuthorization.Authority authority,Map<String,Object> lockedRoot){
        Object tenant=lockedRoot.get("tenant_id");if(authority.platform()?tenant!=null:tenant==null||!authority.scope().id().equals(tenant.toString()))throw new org.springframework.security.access.AccessDeniedException("Activation root must belong to the current scope");
        String id=Objects.requireNonNull(lockedRoot.get("id")).toString();var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new PolicyModel.Text(Long.toString(authority.actor())));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"recentTotp")),new PolicyModel.Text(authority.recentTotp()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),new PolicyModel.Text(id));
        for(String prefix:List.of("current","proposed")){
            facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+"Exists"))),new PolicyModel.Flag(true));
            for(String key:List.of("code","name","createdBy","enabled","cronTimezone","fixedRateSeconds","executionStrategy","misfireStrategy","failureScheduleStrategy","parameterStrategy","batchDateOffset"))facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+Character.toUpperCase(key.charAt(0))+key.substring(1)))),new PolicyModel.Text(text(lockedRoot.get(column(key)))));
            for(String key:List.of("description","cronExpression","chainParams")){Object value=lockedRoot.get(column(key));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,(prefix+Character.toUpperCase(key.charAt(0))+key.substring(1)+"Hash"))),new PolicyModel.Text(hash(value==null?"null:":"text:"+value)));}
        }
        String action=((registry).requireExecutionPoints(switch(String.valueOf((authority.platform())) + "|" + String.valueOf(("activate"))){case "false|list" -> Set.of("tenant.scheduling.chain.list"); case "false|read" -> Set.of("tenant.scheduling.chain.read"); case "false|activate" -> Set.of("tenant.scheduling.chain.activate"); case "false|delete" -> Set.of("tenant.scheduling.chain.delete"); case "false|update" -> Set.of("tenant.scheduling.chain.update"); case "false|create" -> Set.of("tenant.scheduling.chain.create"); case "true|list" -> Set.of("platform.scheduling.chain.list"); case "true|read" -> Set.of("platform.scheduling.chain.read"); case "true|activate" -> Set.of("platform.scheduling.chain.activate"); case "true|delete" -> Set.of("platform.scheduling.chain.delete"); case "true|update" -> Set.of("platform.scheduling.chain.update"); case "true|create" -> Set.of("platform.scheduling.chain.create"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());var request=new PolicyModel.Request(Long.toString(authority.actor()),authority.scope(),authority.scope(),action,("scheduling-chain"),true,facts,clock.instant());
        var snapshot=new PbacExecutionService.Snapshot(id,request,authority.grants(),authority.bundle(),authority.bundle().epoch(),authority.observed(),authority.until());new PbacExecutionService(registry,ignored->snapshot,clock,audit,Map.of()).execute(new PbacExecutionService.Invocation((((authority.platform())?"platform.":"tenant.")+"scheduling.chain."+("activate")),id),()->null);
    }
    private static String column(String key){return key.replaceAll("([a-z])([A-Z])","$1_$2").toLowerCase(Locale.ROOT);}
    private static String text(Object value){return value==null?"ABSENT":value instanceof Boolean flag?(flag?"1":"0"):value.toString();}
    private static String hash(String value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
