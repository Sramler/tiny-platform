package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.FieldAccess;
import com.tiny.platform.accesscontrol.domain.pbac.GrantAuthorityLimits;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Source activation and its immutable evidence participate in the grant command transaction. */
public final class JdbcSourceAuthorizationStore {
    private static final PolicyReleaseCodec CODEC = new PolicyReleaseCodec();
    public record Prior(String receiptId, PolicyModel.SourceAuthorization authorization) {}
    private JdbcSourceAuthorizationStore() {}

    public static Prior current(JdbcTemplate jdbc,long binding,PolicyModel.Scope scope,String action,String resource) {
        var rows=jdbc.queryForList("""
            SELECT a.*, c.condition_document actual_condition, c.revision actual_revision,
                   b.generation actual_binding_generation, g.generation actual_condition_generation,
                   r.authorization_sha256 receipt_hash, r.authorization_document receipt_document
            FROM pbac_source_authorization a
            JOIN pbac_source_authorization_receipt r ON r.receipt_id=a.receipt_id
                AND r.role_permission_id=a.role_permission_id AND r.binding_generation=a.binding_generation
                AND r.condition_generation=a.condition_generation AND r.condition_revision=a.condition_revision
                AND BINARY r.condition_sha256=BINARY a.condition_sha256
                AND BINARY r.scope_kind=BINARY a.scope_kind AND BINARY r.scope_id=BINARY a.scope_id
                AND BINARY r.action=BINARY a.action AND BINARY r.resource_type=BINARY a.resource_type
                AND r.activated_epoch=a.activated_epoch AND BINARY r.provenance_kind=BINARY a.provenance_kind
                AND BINARY r.provenance_id=BINARY a.provenance_id
            JOIN pbac_grant_condition c ON c.role_permission_id=a.role_permission_id
            JOIN pbac_authorization_source_revision b ON b.source_kind='ROLE_PERMISSION' AND b.source_id=a.role_permission_id
            JOIN pbac_authorization_source_revision g ON g.source_kind='CONDITION' AND g.source_id=a.role_permission_id
            WHERE a.role_permission_id=? FOR SHARE
            """,binding);
        if(rows.size()!=1) throw new AccessDeniedException("SOURCE_AUTHORIZATION_REQUIRED: existing source has no activation proof");
        var row=rows.getFirst();
        if(number(row,"condition_revision")!=number(row,"actual_revision")
            ||number(row,"binding_generation")!=number(row,"actual_binding_generation")
            ||number(row,"condition_generation")!=number(row,"actual_condition_generation")
            ||!hash((String)row.get("actual_condition")).equals(row.get("condition_sha256"))
            ||!hash((String)row.get("authorization_document")).equals(row.get("authorization_sha256"))
            ||!row.get("authorization_sha256").equals(row.get("receipt_hash"))
            ||!row.get("authorization_document").equals(row.get("receipt_document"))
            ||!scope.kind().name().equals(row.get("scope_kind"))||!scope.id().equals(row.get("scope_id"))
            ||!action.equals(row.get("action"))||!resource.equals(row.get("resource_type")))
            throw new AccessDeniedException("Source activation proof no longer matches its source");
        var authorization=CODEC.decodeSourceAuthorization(((String)row.get("authorization_document")).getBytes(StandardCharsets.UTF_8));
        if(!authorization.id().equals(row.get("receipt_id"))||!scope.equals(authorization.scope())||!action.equals(authorization.action())||!resource.equals(authorization.resourceType()))
            throw new AccessDeniedException("Source activation target mismatch");
        return new Prior((String)row.get("receipt_id"),authorization);
    }

    public static void activate(JdbcTemplate jdbc,OperationRegistry registry,long binding,PolicyModel.Scope scope,String action,String resource,
                         Prior prior,String commandId,long epoch,LocalDateTime now) {
        write(jdbc,registry,binding,scope,action,resource,prior,prior==null?List.of():prior.authorization().allowPolicies(),commandId,epoch,now,null,null);
    }
    public static void activateWithGrantLimits(JdbcTemplate jdbc,OperationRegistry registry,long binding,PolicyModel.Scope scope,String action,String resource,
                         Prior prior,String commandId,long epoch,LocalDateTime now,com.tiny.platform.accesscontrol.domain.pbac.GrantAuthorityLimits limits){
        if(limits!=null&&!JdbcGrantAuthorityLimitsStore.requiresLimits(action,registry))throw new IllegalArgumentException("Only independent grant authority has ceilings");
        write(jdbc,registry,binding,scope,action,resource,prior,prior==null?List.of():prior.authorization().allowPolicies(),commandId,epoch,now,limits,null);
    }
    public static void activateWithGrantLimitsAndFields(JdbcTemplate jdbc,OperationRegistry registry,long binding,PolicyModel.Scope scope,String action,String resource,
            Prior prior,String commandId,long epoch,LocalDateTime now,GrantAuthorityLimits limits,FieldAccess.Rules fields) {
        write(jdbc,registry,binding,scope,action,resource,prior,prior==null?List.of():prior.authorization().allowPolicies(),commandId,epoch,now,limits,fields);
    }
    /** New template-derived sources preserve the complete reviewed allow intersection. */
    public static void activateInherited(JdbcTemplate jdbc,OperationRegistry registry,long binding,PolicyModel.Scope scope,String action,String resource,
                                        List<PolicyModel.Policy> inheritedAllows,String commandId,long epoch,LocalDateTime now) {
        if(inheritedAllows==null || inheritedAllows.isEmpty())throw new IllegalArgumentException("Explicit inherited allow constraints required");
        activateInherited(jdbc,registry,binding,scope,action,resource,inheritedAllows,commandId,epoch,now,null,null);
    }
    public static void activateInherited(JdbcTemplate jdbc,OperationRegistry registry,long binding,PolicyModel.Scope scope,String action,String resource,
                                        List<PolicyModel.Policy> inheritedAllows,String commandId,long epoch,LocalDateTime now,
                                        com.tiny.platform.accesscontrol.domain.pbac.GrantAuthorityLimits limits){
        if(inheritedAllows==null||inheritedAllows.isEmpty())throw new IllegalArgumentException("Explicit inherited allow constraints required");
        activateInherited(jdbc,registry,binding,scope,action,resource,inheritedAllows,commandId,epoch,now,limits,null);
    }
    public static void activateInherited(JdbcTemplate jdbc,OperationRegistry registry,long binding,PolicyModel.Scope scope,String action,String resource,
                                        List<PolicyModel.Policy> inheritedAllows,String commandId,long epoch,LocalDateTime now,
                                        GrantAuthorityLimits limits,FieldAccess.Rules fields){
        if(inheritedAllows==null||inheritedAllows.isEmpty())throw new IllegalArgumentException("Explicit inherited allow constraints required");
        var capabilities=registry.requireAction(action).fieldCapabilities();
        if(capabilities!=null){
            if(fields==null)throw new IllegalArgumentException("Template field rules required");
            capabilities.validate(fields);
        }else if(fields!=null)throw new IllegalArgumentException("Unsupported template field rules");
        write(jdbc,registry,binding,scope,action,resource,null,List.copyOf(inheritedAllows),commandId,epoch,now,limits,fields);
    }
    private static void write(JdbcTemplate jdbc,OperationRegistry registry,long binding,PolicyModel.Scope scope,String action,String resource,
                              Prior prior,List<PolicyModel.Policy> allows,String commandId,long epoch,LocalDateTime now,com.tiny.platform.accesscontrol.domain.pbac.GrantAuthorityLimits explicitLimits,FieldAccess.Rules explicitFields) {
        if(explicitLimits!=null&&!JdbcGrantAuthorityLimitsStore.requiresLimits(action,registry))throw new IllegalArgumentException("Only grant administration has ceilings");
        var limitStore=new JdbcGrantAuthorityLimitsStore(jdbc,registry);
        var limits=explicitLimits;
        if(JdbcGrantAuthorityLimitsStore.requiresLimits(action,registry)&&limits==null){
            if(prior==null)throw new AccessDeniedException("Explicit grant authority ceiling selection required");
            limits=limitStore.readForAction(prior.receiptId(),action);
        }
        var rows=jdbc.queryForList("""
            SELECT c.condition_document,c.revision,b.generation binding_generation,g.generation condition_generation
            FROM pbac_grant_condition c
            JOIN pbac_authorization_source_revision b ON b.source_kind='ROLE_PERMISSION' AND b.source_id=c.role_permission_id
            JOIN pbac_authorization_source_revision g ON g.source_kind='CONDITION' AND g.source_id=c.role_permission_id
            WHERE c.role_permission_id=? FOR SHARE
            """,binding);
        if(rows.size()!=1)throw new AccessDeniedException("Current source activation state unavailable");
        var row=rows.getFirst();String receipt="grant:"+commandId;
        var authorization=new PolicyModel.SourceAuthorization(receipt,scope,action,resource,
            allows,explicitFields!=null?explicitFields:prior==null?null:prior.authorization().fieldRules());
        String document=new String(CODEC.encodeSourceAuthorization(authorization),StandardCharsets.UTF_8);
        String columns="receipt_id,role_permission_id,binding_generation,condition_generation,condition_revision,condition_sha256,scope_kind,scope_id,action,resource_type,authorization_document,authorization_sha256,activated_epoch,provenance_kind,provenance_id,created_at";
        Object[] values={receipt,binding,number(row,"binding_generation"),number(row,"condition_generation"),number(row,"revision"),hash((String)row.get("condition_document")),scope.kind().name(),scope.id(),action,resource,document,hash(document),epoch,"GRANT_COMMAND",commandId,now};
        if(jdbc.update("INSERT INTO pbac_source_authorization_receipt("+columns+") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",values)!=1)
            throw new IllegalStateException("Source activation receipt insert failed");
        if(JdbcGrantAuthorityLimitsStore.requiresLimits(action,registry))limitStore.append(receipt,java.util.Objects.requireNonNull(limits));
        if(prior==null) {
            if(jdbc.update("INSERT INTO pbac_source_authorization("+columns+") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",values)!=1)
                throw new IllegalStateException("Source activation insert failed");
        } else {
            if(jdbc.update("""
                UPDATE pbac_source_authorization SET receipt_id=?,binding_generation=?,condition_generation=?,condition_revision=?,
                    condition_sha256=?,scope_kind=?,scope_id=?,action=?,resource_type=?,authorization_document=?,authorization_sha256=?,
                    activated_epoch=?,provenance_kind='GRANT_COMMAND',provenance_id=?,created_at=?
                WHERE role_permission_id=? AND receipt_id=?
                """,receipt,values[2],values[3],values[4],values[5],scope.kind().name(),scope.id(),action,resource,document,hash(document),epoch,commandId,now,binding,prior.receiptId())!=1)
                throw new AccessDeniedException("Source activation CAS failed");
        }
    }
    private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
