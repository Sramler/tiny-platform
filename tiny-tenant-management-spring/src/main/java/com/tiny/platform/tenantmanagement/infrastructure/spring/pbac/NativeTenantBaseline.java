package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Reads the explicitly chosen immutable native publication, never inferring a baseline from names. */
@Component
public final class NativeTenantBaseline {
    public record Snapshot(String id,String version,String key,String sha256,Map<String,Object> payload){}
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final TenantBaselineTemplateValidator validator;
    private final OperationRegistry registry;
    private final PolicyReleaseCodec codec=new PolicyReleaseCodec();
    public NativeTenantBaseline(DataSource source,ObjectMapper mapper,TenantBaselineTemplateValidator validator,OperationRegistry registry){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.mapper=mapper;this.validator=validator;this.registry=registry;
    }
    public Snapshot lock(String id,String version,String expectedSha256){
        if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))
            throw new IllegalStateException("Native template requires owning repeatable-read transaction");
        if(id==null || !id.matches("[1-9][0-9]{0,18}") || version==null || !version.matches("[1-9][0-9]{0,9}")
            || expectedSha256==null || !expectedSha256.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Explicit template id/version/digest required");
        var rows=jdbc.queryForList("SELECT a.id,a.version,a.asset_key,a.payload_json FROM workflow_governance_asset a "
            +"WHERE a.id=? AND a.version=? AND a.scope_type='PLATFORM' AND a.tenant_id IS NULL AND a.asset_type='TEMPLATE' AND a.status='PUBLISHED' "
            +"AND EXISTS(SELECT 1 FROM workflow_governance_asset_head h WHERE h.asset_type='TEMPLATE' AND BINARY h.asset_key=BINARY a.asset_key) FOR SHARE",
            Long.parseLong(id),Integer.parseInt(version));
        if(rows.size()!=1)throw new AccessDeniedException("Chosen native template publication unavailable");
        var row=rows.getFirst();String key=(String)row.get("asset_key"),document=(String)row.get("payload_json");
        if(document==null || document.getBytes(StandardCharsets.UTF_8).length>1048576)throw new AccessDeniedException("Native template budget exceeded");
        var payload=validator.validate(key,mapper.readValue(document,new tools.jackson.core.type.TypeReference<Map<String,Object>>(){}));
        String digest=sha256(document.getBytes(StandardCharsets.UTF_8));
        if(!MessageDigest.isEqual(digest.getBytes(StandardCharsets.US_ASCII),expectedSha256.getBytes(StandardCharsets.US_ASCII)))
            throw new AccessDeniedException("Chosen native template content changed");
        return new Snapshot(id,version,key,digest,payload);
    }
    @SuppressWarnings("unchecked")
    public List<PolicyModel.Policy> policies(Snapshot snapshot,long tenantId){
        if(tenantId<=0)throw new IllegalArgumentException("New tenant identity required");
        var target=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,Long.toString(tenantId));
        var policies=new ArrayList<PolicyModel.Policy>();
        for(var raw:(List<?>)snapshot.payload().get("policies")){
            var policy=(Map<String,Object>)raw;String action=(String)policy.get("action");
            var operation=registry.requireAction(action);
            policies.add(new PolicyModel.Policy("tenant-"+tenantId+":"+policy.get("id"),target,action,operation.resourceType(),
                PolicyModel.Effect.valueOf((String)policy.get("effect")),codec.decodeCondition(mapper.writeValueAsBytes(policy.get("condition"))),Set.of()));
        }
        return List.copyOf(policies);
    }
    private static String sha256(byte[] bytes){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }

    public com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry operationRegistry(){return registry;}
}
