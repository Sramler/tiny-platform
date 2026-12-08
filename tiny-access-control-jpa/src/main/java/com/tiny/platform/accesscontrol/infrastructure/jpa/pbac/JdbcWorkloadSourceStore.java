package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import java.nio.charset.StandardCharsets;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Reads only independently approved source generations; legacy grants are never a fallback. */
public final class JdbcWorkloadSourceStore {
    public record Proof(String sourceId,String principalId,long generation,String definitionSha256,
                        String credentialDigest,Instant startsAt,Instant endsAt,String approvalReceiptId) {
        public Instant authorityBoundary() { return endsAt == null ? Instant.MAX : endsAt; }
    }
    public record Grant(int ordinal,String scopeType,Long scopeId,String action,String resourceType,String conditionDocument) {}
    /** Constructed only after the source, immutable approval receipt and definition digest are verified. */
    public static final class Source {
        private final Proof proof;
        private final List<Grant> grants;
        private Source(Proof proof,List<Grant> grants) { this.proof=proof;this.grants=List.copyOf(grants); }
        public Proof proof(){return proof;}
        public List<Grant> grants(){return grants;}
        /** Preserve the formally approved positive rule; the PDP still applies current prohibitions. */
        public List<PolicyModel.Grant> authorizedGrants(PolicyModel.Scope scope,String action,OperationRegistry registry) {
            var operation=registry.requireAction(action);
            Long scopeId=scope.kind()==PolicyModel.ScopeKind.PLATFORM?null:Long.valueOf(scope.id());
            String subject="workload:"+proof.principalId();
            var result=new ArrayList<PolicyModel.Grant>();
            for(var row:grants) {
                if(!row.scopeType().equals(scope.kind().name())||!Objects.equals(row.scopeId(),scopeId)||!row.action().equals(action))continue;
                if(!operation.resourceType().equals(row.resourceType()))throw denied();
                var condition=GrantSourceConditions.decode(row.conditionDocument());
                operation.attributeSchema().validate(condition);
                var authorization=new PolicyModel.SourceAuthorization("workload-approval:"+proof.approvalReceiptId(),scope,action,row.resourceType(),List.of());
                result.add(new PolicyModel.Grant("workload-source:"+proof.sourceId()+":"+row.ordinal(),proof.sourceId(),subject,scope,action,row.resourceType(),condition,proof.startsAt(),proof.authorityBoundary(),authorization));
            }
            return List.copyOf(result);
        }
    }
    private final JdbcTemplate jdbc;
    private final ZoneId zone;
    public JdbcWorkloadSourceStore(DataSource source,ZoneId zone) { this(new JdbcTemplate(Objects.requireNonNull(source)),zone); }
    JdbcWorkloadSourceStore(JdbcTemplate jdbc,ZoneId zone) { this.jdbc=Objects.requireNonNull(jdbc);this.zone=Objects.requireNonNull(zone); }
    public Source readCurrent(String principal,Instant now) { return read(principal,null,now); }
    public Source verify(Proof original,Instant now) {
        Objects.requireNonNull(original);validate(original);
        return read(original.principalId(),original,now);
    }
    private Source read(String principal,Proof original,Instant now) {
        if(!TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Owned workload source transaction required");
        if(principal==null||!principal.matches("[a-z0-9]+(?:-[a-z0-9]+)*")||principal.length()>64||now==null) throw denied();
        var heads=jdbc.queryForList("SELECT current_source_id,current_generation FROM pbac_workload_source_head WHERE principal_id=? FOR SHARE",principal);
        if(heads.size()!=1) throw denied();
        String source=heads.getFirst().get("current_source_id").toString();
        long generation=((Number)heads.getFirst().get("current_generation")).longValue();
        if(original!=null&&(!source.equals(original.sourceId())||generation!=original.generation())) throw denied();
        var rows=jdbc.queryForList("SELECT source_id,principal_id,generation,credential_digest,starts_at,ends_at,status,revision,approval_receipt_id,definition_sha256 FROM pbac_workload_source WHERE source_id=? FOR SHARE",source);
        if(rows.size()!=1) throw denied();
        var r=rows.getFirst();
        var proof=new Proof(r.get("source_id").toString(),r.get("principal_id").toString(),((Number)r.get("generation")).longValue(),r.get("definition_sha256").toString(),r.get("credential_digest").toString(),instant(r.get("starts_at")),instant(r.get("ends_at")),r.get("approval_receipt_id").toString());
        validate(proof);
        if(!principal.equals(proof.principalId())||generation!=proof.generation()||!"ACTIVE".equals(r.get("status"))||((Number)r.get("revision")).longValue()!=1
            ||now.isBefore(proof.startsAt())||!now.isBefore(proof.authorityBoundary())||original!=null&&!original.equals(proof)) throw denied();
        var approvals=jdbc.queryForList("SELECT source_id,definition_sha256,proposer_id,approver_id FROM pbac_workload_source_approval_receipt WHERE receipt_id=? FOR SHARE",proof.approvalReceiptId());
        if(approvals.size()!=1) throw denied();
        var approval=approvals.getFirst();
        if(!proof.sourceId().equals(approval.get("source_id"))||!proof.definitionSha256().equals(approval.get("definition_sha256"))
            ||approval.get("proposer_id")==null||approval.get("approver_id")==null||approval.get("proposer_id").equals(approval.get("approver_id"))) throw denied();
        var grants=jdbc.query("SELECT ordinal,scope_type,scope_id,action,resource_type,condition_document FROM pbac_workload_source_grant WHERE source_id=? ORDER BY ordinal LIMIT 129 FOR SHARE",
            (rs,n)->new Grant(rs.getInt(1),rs.getString(2),(Long)rs.getObject(3),rs.getString(4),rs.getString(5),rs.getString(6)),source);
        try { if(!proof.definitionSha256().equals(definitionSha256(proof,grants))) throw denied(); }
        catch(RuntimeException invalidDefinition) { throw denied(); }
        return new Source(proof,grants);
    }
    private static final Set<String> PLATFORM_EXPORT_ACTIONS = Set.of(
            "platform:export:submit", "platform:export:execute", "platform:export:publish",
            "platform:export:download", "platform:export:field", "platform:export:usage-row");

    public static boolean supportsStandingSource(String principal, List<Grant> grants) {
        if (grants.stream().anyMatch(grant -> !"PLATFORM".equals(grant.scopeType()) || grant.scopeId() != null)) {
            return false;
        }
        return switch (principal) {
            case "demo-generator" -> grants.size() == 1 && "platform:demo:usage:generate".equals(grants.getFirst().action());
            case "export-worker" -> {
                var actions = new HashSet<>(grants.stream().map(Grant::action).toList());
                var testDataActions = new HashSet<>(PLATFORM_EXPORT_ACTIONS);
                testDataActions.remove("platform:export:field");
                yield actions.size() == grants.size()
                        && (PLATFORM_EXPORT_ACTIONS.equals(actions) || testDataActions.equals(actions));
            }
            default -> false;
        };
    }

    /** Canonical reviewed definition, shared with the sole formal publication command. */
    public static String definitionSha256(Proof proof,List<Grant> grants) {
        validate(proof);
        if(grants==null||grants.isEmpty()||grants.size()>128) throw denied();
        if (proof.endsAt() == null && !supportsStandingSource(proof.principalId(), grants)) throw denied();
        var codec=new PolicyReleaseCodec();var canonical=new ArrayList<Object>();
        int ordinal=0;
        for(var grant:grants) {
            if(grant==null||grant.ordinal()!=ordinal++||grant.action()==null||grant.action().isBlank()||grant.resourceType()==null||grant.resourceType().isBlank()||grant.conditionDocument()==null||grant.conditionDocument().isBlank()
                ||!("PLATFORM".equals(grant.scopeType())&&grant.scopeId()==null||"TENANT".equals(grant.scopeType())&&grant.scopeId()!=null&&grant.scopeId()>0)) throw denied();
            var condition=codec.decodeCondition(grant.conditionDocument().getBytes(StandardCharsets.UTF_8));
            canonical.add(Arrays.asList(grant.ordinal(),grant.scopeType(),grant.scopeId(),grant.action(),grant.resourceType(),HexFormat.of().formatHex(codec.encodeCondition(condition))));
        }
        try {
            var definition=List.of(proof.sourceId(),proof.principalId(),proof.generation(),proof.credentialDigest(),proof.startsAt().toString(),proof.endsAt() == null ? "UNTIL_REVOKED" : proof.endsAt().toString(),proof.approvalReceiptId(),canonical);
            byte[] bytes=new tools.jackson.databind.ObjectMapper().writeValueAsBytes(definition);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch(java.security.NoSuchAlgorithmException e) {throw new IllegalStateException(e);}
    }
    private static void validate(Proof p) {
        try {
            if(p==null||!UUID.fromString(p.sourceId()).toString().equals(p.sourceId())||!UUID.fromString(p.approvalReceiptId()).toString().equals(p.approvalReceiptId())
                ||p.principalId()==null||!p.principalId().matches("[a-z0-9]+(?:-[a-z0-9]+)*")||p.principalId().length()>64||p.generation()<1
                ||p.definitionSha256()==null||!p.definitionSha256().matches("[a-f0-9]{64}")||p.credentialDigest()==null||!p.credentialDigest().matches("[a-f0-9]{64}")
                ||p.startsAt()==null||p.startsAt().getNano()%1000!=0
                ||(p.endsAt()==null ? !Set.of("demo-generator", "export-worker").contains(p.principalId()) : !p.startsAt().isBefore(p.endsAt())||p.endsAt().getNano()%1000!=0)) throw denied();
        } catch(IllegalArgumentException|NullPointerException e) {throw denied();}
    }
    private Instant instant(Object value) {
        if(value == null) return null;
        if(value instanceof java.sql.Timestamp t)return t.toLocalDateTime().atZone(zone).toInstant();
        if(value instanceof LocalDateTime t)return t.atZone(zone).toInstant();
        throw denied();
    }
    private static AccessDeniedException denied() { return new AccessDeniedException("Original approved workload source is unavailable or changed"); }
}
