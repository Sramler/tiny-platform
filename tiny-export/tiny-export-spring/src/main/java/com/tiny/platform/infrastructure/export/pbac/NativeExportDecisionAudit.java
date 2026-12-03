package com.tiny.platform.infrastructure.export.pbac;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import java.util.*;import java.util.function.Consumer;
import org.springframework.stereotype.Component;import org.springframework.transaction.annotation.*;
import tools.jackson.databind.ObjectMapper;
/** Current authorization decisions for native export/demo join their owning mutation transaction. */
@Component
public class NativeExportDecisionAudit implements Consumer<List<PbacExecutionService.AuditRecord>> {
 private final AuthorizationAuditLogRepository repository;private final ObjectMapper mapper;
 public NativeExportDecisionAudit(AuthorizationAuditLogRepository repository,ObjectMapper mapper){this.repository=Objects.requireNonNull(repository);this.mapper=Objects.requireNonNull(mapper);}
 @Override @Transactional(propagation=Propagation.MANDATORY) public void accept(List<PbacExecutionService.AuditRecord> records){if(records.isEmpty()||records.size()>16384)throw new IllegalArgumentException("Bounded actual native decisions required");for(var record:records){boolean platform=record.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;var entry=new AuthorizationAuditLog();entry.setEventType("PBAC_DECISION");if(record.subjectId().matches("[1-9][0-9]*"))entry.setActorUserId(Long.parseLong(record.subjectId()));entry.setTenantId(platform?null:Long.valueOf(record.scope().id()));entry.setScopeType(platform?"PLATFORM":"TENANT");entry.setScopeId(platform?null:Long.valueOf(record.scope().id()));entry.setModule("native-export-demo");entry.setResourcePermission(record.invocation().executionPoint());entry.setEventDetail(mapper.writeValueAsString(Map.of("subject",record.subjectId(),"target",record.invocation().resourceId(),"releaseEpoch",Long.toString(record.policyEpoch()))));entry.setResult(record.decision().outcome().name());repository.save(entry);}repository.flush();}
}
