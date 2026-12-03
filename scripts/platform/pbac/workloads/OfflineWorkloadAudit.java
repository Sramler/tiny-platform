import java.time.*;import java.util.*;import org.springframework.transaction.annotation.*;import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;import tools.jackson.databind.ObjectMapper;
/** Same owning JPA transaction, explicitly technical operator identity, never a USER. */
public class OfflineWorkloadAudit {
 private final AuthorizationAuditLogRepository repository;private final ObjectMapper mapper;private final Clock clock;
 public OfflineWorkloadAudit(AuthorizationAuditLogRepository repository,ObjectMapper mapper,Clock clock){this.repository=repository;this.mapper=mapper;this.clock=clock;}
 @Transactional(propagation=Propagation.MANDATORY)
 public void append(String operator,String planSha,Map<String,Object> binding,int count){
  if(!TransactionSynchronizationManager.isActualTransactionActive()||operator==null||operator.isBlank()||operator.length()>100||!planSha.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Actual offline operator and owning transaction required");
  var e=new AuthorizationAuditLog();e.setEventType("PBAC_WORKLOAD_REGISTER");e.setActorUserId(null);e.setScopeType("PLATFORM");e.setScopeId(null);e.setTenantId(null);e.setModule("offline-workload");e.setResourcePermission("REGISTER_FINITE_BATCH");e.setResult("SUCCESS");e.setCreatedAt(LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));e.setEventDetail(mapper.writeValueAsString(Map.of("kind","OFFLINE_OPERATOR_WORKLOAD_REGISTRATION","operatorIdentity",operator,"runtimeActorFabricated",false,"reviewedPlanSha256",planSha,"targetBinding",binding,"principalCount",5,"grantCount",count)));repository.saveAndFlush(e);
 }
}
