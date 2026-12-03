import java.time.*;
import java.util.*;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import tools.jackson.databind.ObjectMapper;

/** Technical installation audit, in the same JPA transaction; never fabricates a USER identity. */
public class OfflineHumanWorkloadGovernanceAudit {
    private final AuthorizationAuditLogRepository repository;
    private final ObjectMapper mapper;
    private final Clock clock;
    public OfflineHumanWorkloadGovernanceAudit(AuthorizationAuditLogRepository repository,ObjectMapper mapper,Clock clock) {
        this.repository=Objects.requireNonNull(repository);this.mapper=Objects.requireNonNull(mapper);this.clock=Objects.requireNonNull(clock);
    }
    @Transactional(propagation=Propagation.MANDATORY)
    public void append(String operator,String inputHash,String operation,Object target,Object result) {
        if(!TransactionSynchronizationManager.isActualTransactionActive()||operator==null||operator.isBlank()||operator.length()>100
                ||inputHash==null||!inputHash.matches("[a-f0-9]{64}")||!Set.of("PROVISION","REVOKE").contains(operation))
            throw new IllegalArgumentException("Explicit technical operator and owning transaction required");
        var event=new AuthorizationAuditLog();
        event.setEventType("PBAC_HUMAN_WORKLOAD_"+operation);event.setActorUserId(null);event.setScopeType("PLATFORM");
        event.setScopeId(null);event.setTenantId(null);event.setModule("offline-workload-governance");
        event.setResourcePermission(operation);event.setResult("SUCCESS");event.setCreatedAt(LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC));
        event.setEventDetail(mapper.writeValueAsString(Map.of("operatorIdentity",operator,"reviewedPlanSha256",inputHash,
                "targetBinding",target,"result",result,"runtimeActorFabricated",false)));
        repository.saveAndFlush(event);
    }
}
