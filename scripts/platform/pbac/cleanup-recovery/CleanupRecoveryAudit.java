import java.time.*;import java.util.*;import java.util.function.Consumer;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import tools.jackson.databind.ObjectMapper;
/** Real mandatory same-transaction audit; no fabricated user identity. */
public class CleanupRecoveryAudit implements com.tiny.platform.infrastructure.export.demo.NativeDemoCleanupRecoveryMaintenance.BoundAudit {
 private final javax.sql.DataSource source;private final org.springframework.transaction.PlatformTransactionManager manager;
 public javax.sql.DataSource dataSource(){return source;} public org.springframework.transaction.PlatformTransactionManager transactionManager(){return manager;}
 private final AuthorizationAuditLogRepository repository;private final ObjectMapper mapper;private final String operator;
 public CleanupRecoveryAudit(AuthorizationAuditLogRepository r,ObjectMapper m,String o,javax.sql.DataSource source,org.springframework.transaction.PlatformTransactionManager manager){this.source=source;this.manager=manager;repository=Objects.requireNonNull(r);mapper=Objects.requireNonNull(m);operator=Objects.requireNonNull(o);}
 @Override @Transactional(propagation=Propagation.MANDATORY) public void accept(List<PbacExecutionService.AuditRecord> records){
  if(!TransactionSynchronizationManager.isActualTransactionActive()||records.isEmpty())throw new IllegalStateException("Owning transaction and decision required");
  var first=records.getFirst();boolean platform=first.scope().kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM;
  var event=new AuthorizationAuditLog();event.setEventType("PBAC_CLEANUP_RECOVERY");event.setActorUserId(null);event.setScopeType(platform?"PLATFORM":"TENANT");event.setScopeId(platform?null:Long.valueOf(first.scope().id()));event.setTenantId(platform?null:Long.valueOf(first.scope().id()));event.setModule("offline-cleanup-recovery");event.setResourcePermission(first.invocation().executionPoint());event.setResult(records.getLast().decision().outcome().name());event.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));event.setEventDetail(mapper.writeValueAsString(Map.of("operator",operator,"records",records)));repository.saveAndFlush(event);
 }
}
