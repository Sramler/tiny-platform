package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.workflow.api.WorkflowBusinessInputPreparer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Only a bound opaque handle may enter workflow input; the salted hash stays in the credential store. */
@Component
public final class TenantProvisionCredentialPreparer implements WorkflowBusinessInputPreparer {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder encoder;
    public TenantProvisionCredentialPreparer(DataSource source,PasswordEncoder encoder) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.encoder=encoder;
    }
    @Override public Set<String> processKeys(){return Set.of("platform_tenant_onboarding");}
    @Override public Map<String,Object> prepare(String processKey,String definition,Map<String,Object> input) {
        if(!processKeys().contains(processKey) || definition==null || definition.isBlank() || definition.length()>255
            || !TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new AccessDeniedException("Native onboarding preparation requires owning write transaction and exact definition");
        Long actor=CurrentActorResolver.resolveUserId(SecurityContextHolder.getContext().getAuthentication());
        if(actor==null || actor<=0 || !"PLATFORM".equals(TenantContext.getActiveScopeType())
            || TenantContext.getActiveScopeId()!=null || TenantContext.getActiveTenantId()!=null)
            throw new AccessDeniedException("Stable platform onboarding actor required");
        if(input.containsKey("initialAdminCredentialHandle") || input.containsKey("passwordHash"))
            throw new AccessDeniedException("Credential handles are issued only by the owning domain");
        String code=text(input,"tenantCode",64),request=text(input,"requestId",128);
        if(!code.matches("[a-z0-9][a-z0-9-]{1,31}"))throw new IllegalArgumentException("Canonical tenantCode required");
        String password=text(input,"initialAdminPassword",20),confirm=text(input,"initialAdminConfirmPassword",20);
        if(password.length()<6 || !password.equals(confirm))throw new IllegalArgumentException("Initial administrator credential confirmation invalid");
        if(input.containsKey("password") || input.containsKey("secret") || input.containsKey("clientSecret"))
            throw new IllegalArgumentException("Unsupported credential input");
        String handle=UUID.randomUUID().toString(),hash=encoder.encode(password);
        if(hash==null || hash.isBlank() || hash.equals(password) || hash.length()>512)throw new IllegalStateException("Salted credential encoder required");
        if(jdbc.update("INSERT INTO pbac_tenant_provision_credential(handle,subject_id,definition_id,request_id,tenant_code,password_hash,expires_at) VALUES(?,?,?,?,?,?,?)",
            handle,actor,definition,request,code,hash,Timestamp.from(Instant.now().plusSeconds(86400)))!=1)
            throw new IllegalStateException("Prepared onboarding credential persistence failed");
        var prepared=new LinkedHashMap<>(input);
        prepared.remove("initialAdminPassword");prepared.remove("initialAdminConfirmPassword");
        prepared.put("initialAdminCredentialHandle",handle);
        return Collections.unmodifiableMap(prepared);
    }
    private static String text(Map<String,Object> input,String key,int limit) {
        if(!(input.get(key) instanceof String value) || value.isBlank() || value.length()>limit)
            throw new IllegalArgumentException("Required bounded onboarding field: "+key);
        return value;
    }

    /** The owning onboarding transaction consumes the original submitter's prepared credential once. */
    public String consume(String handle,long submittedSubjectId,String definition,String requestId,
                          String tenantCode,long workflowRequestId,long tenantId) {
        if(handle==null || !handle.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
            || submittedSubjectId<=0 || workflowRequestId<=0 || tenantId<=0
            || !TransactionSynchronizationManager.isActualTransactionActive()
            || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
            throw new AccessDeniedException("Bound onboarding credential consumption requires owning transaction");
        record Credential(long subject,String definition,String request,String code,String hash,Instant expiry,
                          Long consumedRequest,Long consumedTenant){}
        var rows=jdbc.query("SELECT subject_id,definition_id,request_id,tenant_code,password_hash,expires_at,consumed_request_id,consumed_tenant_id FROM pbac_tenant_provision_credential WHERE handle=? FOR UPDATE",
            (rs,row)->new Credential(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5),
                rs.getTimestamp(6).toInstant(),rs.getObject(7,Long.class),rs.getObject(8,Long.class)),handle);
        if(rows.size()!=1)throw new AccessDeniedException("Prepared onboarding credential unavailable");
        var credential=rows.getFirst();
        if(credential.subject()!=submittedSubjectId || !Objects.equals(credential.definition(),definition)
            || !Objects.equals(credential.request(),requestId) || !Objects.equals(credential.code(),tenantCode)
            || !Instant.now().isBefore(credential.expiry()) || credential.consumedRequest()!=null || credential.consumedTenant()!=null)
            throw new AccessDeniedException("Prepared onboarding credential binding expired or consumed");
        if(jdbc.update("UPDATE pbac_tenant_provision_credential SET consumed_request_id=?,consumed_tenant_id=? WHERE handle=? AND consumed_request_id IS NULL AND consumed_tenant_id IS NULL",
            workflowRequestId,tenantId,handle)!=1)throw new AccessDeniedException("Prepared onboarding credential consumption conflicted");
        TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
            @Override public void beforeCommit(boolean readOnly){
                if(!Instant.now().isBefore(credential.expiry()))throw new AccessDeniedException("Prepared onboarding credential expired before commit");
            }
        });
        return credential.hash();
    }
}
