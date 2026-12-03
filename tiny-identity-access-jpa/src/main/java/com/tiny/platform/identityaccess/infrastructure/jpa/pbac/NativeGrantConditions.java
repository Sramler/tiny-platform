package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

/** Current native predicates and their reviewed activation, fenced by the exact source generations. */
public final class NativeGrantConditions {
    private static final tools.jackson.databind.json.JsonMapper JSON=tools.jackson.databind.json.JsonMapper.builder().build();
    public record AuthorizedCondition(String conditionDocument,String authorizationDocument) {}
    private NativeGrantConditions() {}
    public static Map<Long,AuthorizedCondition> read(JdbcTemplate jdbc,List<Long> identities) {
        var ids=new ArrayList<>(new LinkedHashSet<>(identities)); ids.sort(Long::compare);
        var conditions=new LinkedHashMap<Long,AuthorizedCondition>();
        for(int start=0;start<ids.size();start+=128) {
            var batch=ids.subList(start,Math.min(ids.size(),start+128));
            var placeholders=String.join(",",java.util.Collections.nCopies(batch.size(),"?"));
            jdbc.query("""
                SELECT c.role_permission_id,c.condition_document,c.revision,
                       a.condition_revision,a.condition_sha256,a.authorization_document,a.authorization_sha256,
                       a.binding_generation,a.condition_generation,b.generation current_binding_generation,
                       g.generation current_condition_generation,a.scope_kind,a.scope_id,a.action,a.resource_type,
                       rp.tenant_id,p.permission_code,a.receipt_id
                FROM pbac_grant_condition c
                JOIN role_permission rp ON rp.id=c.role_permission_id
                JOIN permission p ON p.id=rp.permission_id AND p.normalized_tenant_id=rp.normalized_tenant_id
                JOIN pbac_source_authorization a ON a.role_permission_id=c.role_permission_id
                JOIN pbac_source_authorization_receipt r ON r.receipt_id=a.receipt_id
                    AND r.role_permission_id=a.role_permission_id AND r.binding_generation=a.binding_generation
                    AND r.condition_generation=a.condition_generation AND r.condition_revision=a.condition_revision
                    AND BINARY r.condition_sha256=BINARY a.condition_sha256
                    AND BINARY r.scope_kind=BINARY a.scope_kind AND BINARY r.scope_id=BINARY a.scope_id
                    AND BINARY r.action=BINARY a.action AND BINARY r.resource_type=BINARY a.resource_type
                    AND BINARY r.authorization_document=BINARY a.authorization_document
                    AND BINARY r.authorization_sha256=BINARY a.authorization_sha256
                    AND r.activated_epoch=a.activated_epoch AND BINARY r.provenance_kind=BINARY a.provenance_kind
                    AND BINARY r.provenance_id=BINARY a.provenance_id
                JOIN pbac_authorization_source_revision b ON b.source_kind='ROLE_PERMISSION' AND b.source_id=c.role_permission_id
                JOIN pbac_authorization_source_revision g ON g.source_kind='CONDITION' AND g.source_id=c.role_permission_id
                WHERE c.role_permission_id IN (%s) ORDER BY c.role_permission_id FOR SHARE
                """.formatted(placeholders), rs->{while(rs.next()) {
                    String condition=rs.getString("condition_document"),authorization=rs.getString("authorization_document");
                    if(!matches(rs.getLong("revision"),rs.getLong("condition_revision"),rs.getLong("binding_generation"),
                        rs.getLong("current_binding_generation"),rs.getLong("condition_generation"),rs.getLong("current_condition_generation"),
                        condition,rs.getString("condition_sha256"),authorization,rs.getString("authorization_sha256")))
                        throw new IllegalStateException("Source authorization no longer matches the current native source");
                    Long tenant=rs.getObject("tenant_id",Long.class);
                    String scope=tenant==null?"PLATFORM":"TENANT",scopeId=tenant==null?"platform":tenant.toString();
                    var document=JSON.readTree(authorization);
                    if(!rs.getString("receipt_id").equals(document.path("id").asText()) || !scope.equals(rs.getString("scope_kind")) || !scopeId.equals(rs.getString("scope_id"))
                        || !rs.getString("permission_code").equals(rs.getString("action"))
                        || !scope.equals(document.path("scope").path("kind").asText()) || !scopeId.equals(document.path("scope").path("id").asText())
                        || !rs.getString("action").equals(document.path("action").asText())
                        || !rs.getString("resource_type").equals(document.path("resourceType").asText()))
                        throw new IllegalStateException("Source authorization target differs from current permission");
                    conditions.put(rs.getLong("role_permission_id"),new AuthorizedCondition(condition,authorization));
                }return conditions;},batch.toArray());
        }
        return Map.copyOf(conditions);
    }
    static boolean matches(long revision,long reviewedRevision,long binding,long currentBinding,long conditionGeneration,long currentCondition,
                           String condition,String conditionHash,String authorization,String authorizationHash) {
        return revision==reviewedRevision && binding>0 && binding==currentBinding && conditionGeneration>0 && conditionGeneration==currentCondition
            && condition!=null && authorization!=null && !authorization.isBlank() && sha(condition).equals(conditionHash) && sha(authorization).equals(authorizationHash);
    }
    private static String sha(String value) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }
}
