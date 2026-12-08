package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.*;
import tools.jackson.databind.ObjectMapper;
/** Actual row/lifecycle audit joins the same datasource transaction; no independent success receipt is minted. */
@Component
public class NativeDemoUsageMutationAudit implements Consumer<JdbcNativeDemoUsageRows.Mutation> {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

 private final AuthorizationAuditLogRepository repository;private final ObjectMapper mapper;
 public NativeDemoUsageMutationAudit(AuthorizationAuditLogRepository repository,ObjectMapper mapper,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry){this.registry=java.util.Objects.requireNonNull(registry);this.repository=Objects.requireNonNull(repository);this.mapper=Objects.requireNonNull(mapper);}
 @Override @Transactional(propagation=Propagation.MANDATORY)
 public void accept(JdbcNativeDemoUsageRows.Mutation mutation){
  var original=VerifiedCredentialContext.current();boolean platform="PLATFORM".equals(mutation.scopeType());boolean planning=Set.of("GENERATE_RESERVED","GENERATE_RESERVATION_CANCELLED").contains(mutation.verb());boolean lifecycle=planning||Set.of("GENERATE_SUBMITTED","BATCH","PUBLISHED","FAILED","EXPIRED").contains(mutation.verb());
  if(original==null||mutation.actor()<1||original.subjectId()!=mutation.actor()||!Objects.equals(original.scopeType(),mutation.scopeType())||!Objects.equals(original.scopeId(),mutation.scopeId())||!Objects.equals(original.tenantId(),platform?null:mutation.scopeId())
    ||!(platform&&mutation.scopeId()==null||"TENANT".equals(mutation.scopeType())&&mutation.scopeId()!=null&&mutation.scopeId()>0)
    ||(planning&&original.kind()!=VerifiedCredentialContext.Kind.REQUEST)||mutation.releaseEpoch()<1||mutation.commandId()==null||(!lifecycle&&mutation.ids().isEmpty())||mutation.ids().size()>128||mutation.ids().stream().anyMatch(id->!id.matches("[1-9][0-9]*"))
    ||!Set.of("create","update","delete","clear","bulk-delete","generate-row","GENERATE_RESERVED","GENERATE_RESERVATION_CANCELLED","GENERATE_SUBMITTED","BATCH","PUBLISHED","FAILED","EXPIRED").contains(mutation.verb())
    ||!sha(mutation.inputHash())||!sha(mutation.sourceHash())||!digest(mutation.beforeHash())||!digest(mutation.afterHash())||mutation.leaseToken()<0
    ||(mutation.generationId()==null&&mutation.leaseToken()!=0)||((lifecycle||"generate-row".equals(mutation.verb()))&&(mutation.generationId()==null||((planning||"GENERATE_SUBMITTED".equals(mutation.verb()))?mutation.leaseToken()!=0:mutation.leaseToken()<1)))|| (lifecycle&&!sha(mutation.afterHash())))throw new IllegalArgumentException("Original native demo actor/scope and bounded immutable mutation evidence required");
  String action=((registry).requireExecutionPoints(switch(String.valueOf((platform)) + "|" + String.valueOf((mutation.verb().equals("bulk-delete")?"clear":Set.of("create","update","delete","clear").contains(mutation.verb())?mutation.verb():mutation.verb().equals("generate-row")?"create":"generate"))){case "false|list" -> Set.of("demo.usage.native.tenant.list"); case "false|read" -> Set.of("demo.usage.native.tenant.read"); case "false|delete" -> Set.of("demo.usage.native.tenant.delete","demo.usage.native.tenant.delete.commit","demo.usage.native.tenant.delete.prepare"); case "false|generate" -> Set.of("demo.usage.native.tenant.generate","demo.usage.native.tenant.generate.commit","demo.usage.native.tenant.generate.prepare","demo.usage.native.tenant.generate.status"); case "false|update" -> Set.of("demo.usage.native.tenant.update","demo.usage.native.tenant.update.commit","demo.usage.native.tenant.update.prepare"); case "false|create" -> Set.of("demo.usage.native.tenant.create","demo.usage.native.tenant.create.commit","demo.usage.native.tenant.create.prepare"); case "false|clear" -> Set.of("demo.usage.native.tenant.clear","demo.usage.native.tenant.clear.commit","demo.usage.native.tenant.clear.prepare"); case "true|list" -> Set.of("demo.usage.native.platform.list"); case "true|read" -> Set.of("demo.usage.native.platform.read"); case "true|delete" -> Set.of("demo.usage.native.platform.delete","demo.usage.native.platform.delete.commit","demo.usage.native.platform.delete.prepare"); case "true|generate" -> Set.of("demo.usage.native.platform.generate","demo.usage.native.platform.generate.commit","demo.usage.native.platform.generate.prepare","demo.usage.native.platform.generate.status"); case "true|update" -> Set.of("demo.usage.native.platform.update","demo.usage.native.platform.update.commit","demo.usage.native.platform.update.prepare"); case "true|create" -> Set.of("demo.usage.native.platform.create","demo.usage.native.platform.create.commit","demo.usage.native.platform.create.prepare"); case "true|clear" -> Set.of("demo.usage.native.platform.clear","demo.usage.native.platform.clear.commit","demo.usage.native.platform.clear.prepare"); default -> throw new IllegalArgumentException("Unknown execution operation");}).action());
  var detail=new LinkedHashMap<String,Object>();detail.put("commandId",mutation.commandId().toString());detail.put("event",mutation.verb());detail.put("ids",mutation.ids());detail.put("beforeHash",mutation.beforeHash());detail.put("afterHash",mutation.afterHash());detail.put("inputHash",mutation.inputHash());detail.put("sourceHash",mutation.sourceHash());detail.put("generationId",mutation.generationId()==null?null:mutation.generationId().toString());detail.put("leaseToken",Long.toString(mutation.leaseToken()));detail.put("releaseEpoch",Long.toString(mutation.releaseEpoch()));
  if (mutation.submissionCoverage()!=null) detail.put("submissionCoverage",mutation.submissionCoverage());
  String document=mapper.writeValueAsString(detail);if(document.length()>65536)throw new IllegalArgumentException("Bounded native demo audit required");
  var entry=new AuthorizationAuditLog();entry.setEventType("PBAC_MUTATION");entry.setActorUserId(mutation.actor());entry.setTenantId(platform?null:mutation.scopeId());entry.setScopeType(mutation.scopeType());entry.setScopeId(mutation.scopeId());entry.setModule("native-demo-usage");entry.setResourcePermission(action);entry.setEventDetail(document);entry.setResult("SUCCESS");repository.saveAndFlush(entry);
 }
 private static boolean sha(String value){return value!=null&&value.matches("[0-9a-f]{64}");}
 private static boolean digest(String value){return "ABSENT".equals(value)||sha(value);}
}
