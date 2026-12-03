package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.identityaccess.application.port.RegisteredWorkloadCredentialVerifier;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
/** Offline adapter only;
deliberately not an application bean or HTTP controller. */
public final class NativeDemoCleanupRecoveryMaintenance {
    public interface BoundAudit extends Consumer<List<PbacExecutionService.AuditRecord>> {
        DataSource dataSource();
        PlatformTransactionManager transactionManager();
    }
    public record Result(NativeDemoCleanupRecovery.Receipt receipt,JdbcWorkloadSourceStore.Proof serviceSource,long releaseEpoch,Instant maintenanceDeadline){
    }
    public record Review(String operatorIdentity,String ticket,String targetSha256,String runtimeSha256,String planSha256){
        public Review{
            if(operatorIdentity==null||operatorIdentity.isBlank()||ticket==null||ticket.isBlank())throw new IllegalArgumentException("Actual maintenance operator and ticket required");
            for(String hash:List.of(targetSha256,runtimeSha256,planSha256))if(!hash.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Exact frozen maintenance evidence required");
        }
    }
    private final JdbcNativeDemoGenerationCleanup technical;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public NativeDemoCleanupRecoveryMaintenance(DataSource source,PlatformTransactionManager manager,OperationRegistry registry,RegisteredWorkloadCredentialVerifier credentials,Clock clock,ZoneId zone,ObjectMapper mapper,Consumer<List<PbacExecutionService.AuditRecord>> decisions){
        requireWiring(source,manager,decisions);
        this.jdbc=new JdbcTemplate(source);
        this.mapper=Objects.requireNonNull(mapper);
        var store=new JdbcNativeDemoGenerationStore(source,mapper,clock,zone);
        technical=new JdbcNativeDemoGenerationCleanup(source,manager,store,credentials,new JdbcPolicyReleaseStore(source,registry,Set.of(),manager),registry,clock,zone,decisions,ignored->{
            throw new IllegalStateException("Recovery cannot execute physical cleanup");
        }
        );
    }
    public Result recover(NativeDemoCleanupRecovery.Command command,Review review,Runnable liveFence,Instant maintenanceDeadline,boolean rollbackOnly){
        Objects.requireNonNull(review);
        Objects.requireNonNull(liveFence).run();
        return technical.recover(command,liveFence,maintenanceDeadline,rollbackOnly,result->{
            // Primary-key conflict aborts the whole CAS transaction;
            // No silent replay or revived diagnostic.
            jdbc.update("INSERT INTO native_demo_cleanup_recovery_receipt(command_id,generation_id,operator_identity,ticket,target_sha256,runtime_sha256,plan_sha256,result_document) VALUES(?,?,?,?,?,?,?,CAST(? AS JSON))",command.commandId().toString(),command.generationId().toString(),review.operatorIdentity(),review.ticket(),review.targetSha256(),review.runtimeSha256(),review.planSha256(),mapper.writeValueAsString(result));
        }
        );
    }
    public static void requireWiring(DataSource source,PlatformTransactionManager manager,Consumer<List<PbacExecutionService.AuditRecord>> audit){
        DataSource managed=manager instanceof org.springframework.orm.jpa.JpaTransactionManager jpa?jpa.getDataSource():manager instanceof org.springframework.jdbc.datasource.DataSourceTransactionManager jdbc?jdbc.getDataSource():null;
        if(managed!=source||!(audit instanceof BoundAudit bound)||bound.dataSource()!=source||bound.transactionManager()!=manager||!org.springframework.aop.support.AopUtils.isAopProxy(audit))throw new IllegalArgumentException("Same-source transaction manager and mandatory proxied audit required");
        if(!(audit instanceof org.springframework.aop.framework.Advised advised)||java.util.Arrays.stream(advised.getAdvisors()).noneMatch(advisor->advisor.getAdvice() instanceof org.springframework.transaction.interceptor.TransactionInterceptor))throw new IllegalArgumentException("Actual audit transaction interceptor required");
        try{
            var target=org.springframework.aop.support.AopUtils.getTargetClass(audit);
            var attributes=new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource().getTransactionAttribute(target.getMethod("accept",List.class),target);
            if(attributes==null||attributes.getPropagationBehavior()!=org.springframework.transaction.TransactionDefinition.PROPAGATION_MANDATORY)throw new IllegalArgumentException("Mandatory audit transaction required");
        }
        catch(NoSuchMethodException e){
            throw new IllegalArgumentException("Typed audit method required",e);
        }
    }
}
