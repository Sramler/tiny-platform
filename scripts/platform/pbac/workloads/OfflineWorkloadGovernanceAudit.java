import java.time.*;import java.util.*;import org.springframework.transaction.annotation.*;import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
/** Reviewed maintenance operator, actual same JPA transaction; never fabricated USER authentication. */
public class OfflineWorkloadGovernanceAudit {
 private final AuthorizationAuditLogRepository repository;private final tools.jackson.databind.ObjectMapper mapper;private final Clock clock;
 public OfflineWorkloadGovernanceAudit(AuthorizationAuditLogRepository repository,tools.jackson.databind.ObjectMapper mapper,Clock clock){this.repository=Objects.requireNonNull(repository);this.mapper=Objects.requireNonNull(mapper);this.clock=Objects.requireNonNull(clock);}
 @Transactional(propagation=Propagation.MANDATORY)
 public void append(String operator,String planSha,ReviewedWorkloadRegistration.TargetBinding binding,UUID command,String principal,String verb,long before,long after,String inputHash,String resultHash,int grantCount){
  if(!TransactionSynchronizationManager.isActualTransactionActive()||operator==null||operator.isBlank()||operator.length()>100||!planSha.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Explicit reviewed offline operator and owned transaction required");
  var e=new AuthorizationAuditLog();e.setEventType("PBAC_WORKLOAD_GOVERNANCE");e.setActorUserId(null);e.setScopeType("PLATFORM");e.setModule("offline-workload");e.setResourcePermission(verb);e.setResult("SUCCESS");e.setCreatedAt(LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));e.setEventDetail(mapper.writeValueAsString(Map.ofEntries(Map.entry("operatorIdentity",operator),Map.entry("runtimeActorFabricated",false),Map.entry("approvedPlanSha256",planSha),Map.entry("targetBinding",binding),Map.entry("commandId",command.toString()),Map.entry("principal",principal),Map.entry("verb",verb),Map.entry("beforeRevision",before),Map.entry("afterRevision",after),Map.entry("inputHash",inputHash),Map.entry("resultSha256",resultHash),Map.entry("grantCount",grantCount))));repository.saveAndFlush(e);
 }
}
