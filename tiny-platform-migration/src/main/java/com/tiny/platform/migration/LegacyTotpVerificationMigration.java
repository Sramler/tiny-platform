package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.application.pbac.PolicyFactDependencies;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reviewed forward-only evidence transition; historical receipts/releases remain immutable. */
public final class LegacyTotpVerificationMigration implements CustomTaskChange {
    private static final PolicyReleaseCodec CODEC=new PolicyReleaseCodec();
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final Attribute TOTP=new Attribute(Namespace.ENVIRONMENT,"totpRecency");
    private static final String ID="482-legacy-totp-resource-security";
    static boolean references(Condition condition){return PolicyFactDependencies.referenced(List.of(condition)).contains(TOTP);}

    /** Remove only a positive RECENT conjunct. Ambiguous boolean/polarity forms fail closed. */
    static Condition strip(Condition condition) {
        if(!references(condition)) return condition;
        if(condition instanceof Equal e && e.attribute().equals(TOTP) && e.expected().equals(new Text("RECENT"))) return new Constant(true);
        if(condition instanceof All all) {
            var conditions=all.conditions().stream().map(LegacyTotpVerificationMigration::strip)
                .filter(child->!child.equals(new Constant(true))).toList();
            return conditions.isEmpty()?new Constant(true):conditions.size()==1?conditions.getFirst():new All(conditions);
        }
        throw new IllegalStateException("Unreviewed TOTP predicate shape; no generic authentication bypass");
    }
    static SourceAuthorization transform(SourceAuthorization original) {
        var policies=original.allowPolicies().stream().map(policy->{
            if(policy.effect()!=Effect.ALLOW)throw new IllegalStateException("Source restriction must be ALLOW");
            return new Policy(policy.id(),policy.scope(),policy.action(),policy.resourceType(),policy.effect(),strip(policy.condition()),policy.obligations());
        }).toList();
        return new SourceAuthorization(original.id(),original.scope(),original.action(),original.resourceType(),policies);
    }
    @Override public void execute(Database database)throws CustomChangeException {
        try {
            var connection=((JdbcConnection)database.getConnection()).getUnderlyingConnection();
            if(connection.getAutoCommit())throw new IllegalStateException("Transactional transition required");
            var jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
            JsonNode review;
            try(var stream=LegacyTotpVerificationMigration.class.getResourceAsStream("482-legacy-totp-review.json")) {
                if(stream==null)throw new IllegalStateException("Reviewed inventory required");review=JSON.readTree(stream);
            }
            long epoch=Objects.requireNonNull(jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE",Long.class));
            if(epoch==0) {
                // Fresh installations have no legacy approvals to reinterpret.
                if(count(jdbc,"SELECT COUNT(*) FROM pbac_source_authorization")!=0)throw new IllegalStateException("Unexpected source evidence without policy head");
                return;
            }
            if(!review.path("database").asText().equals(jdbc.queryForObject("SELECT DATABASE()",String.class))
                ||!review.path("serverUuid").asText().equals(jdbc.queryForObject("SELECT @@server_uuid",String.class))
                ||epoch!=review.path("epoch").asLong())throw new IllegalStateException("Reviewed deployment/epoch mismatch");
            var stored=jdbc.queryForMap("SELECT document,digest FROM pbac_policy_release WHERE epoch=? FOR SHARE",epoch);
            byte[] bytes=stored.get("document") instanceof byte[] value?value:stored.get("document").toString().getBytes(StandardCharsets.UTF_8);
            if(!sha(bytes).equals(stored.get("digest"))||!sha(bytes).equals(review.path("releaseSha256").asText()))throw new IllegalStateException("Reviewed release changed");
            PolicyRelease release=CODEC.decode(bytes);
            for(var policy:release.policies())if(references(policy.condition()))throw new IllegalStateException("Active policy requires separate reviewed transition");
            for(var constraint:release.platformConstraints())if(references(constraint.condition()))throw new IllegalStateException("Platform constraint must not be weakened");
            requireCounts(jdbc,review);
            var plans=new ArrayList<Plan>();
            for(var expected:review.path("changes")) plans.add(plan(jdbc,expected));
            if(plans.size()!=14)throw new IllegalStateException("Exact reviewed source set required");
            long next=epoch+1;
            byte[] nextDocument=CODEC.encode(new PolicyRelease(next,release.policies(),release.platformConstraints()));
            // Hold the reviewed locks across a complete DML rehearsal and rollback.
            long receipts=count(jdbc,"SELECT COUNT(*) FROM pbac_source_authorization_receipt");
            long releases=count(jdbc,"SELECT COUNT(*) FROM pbac_policy_release");
            var point=connection.setSavepoint("verification_convergence_rehearsal");
            apply(jdbc,plans,epoch,next,nextDocument,review);
            connection.rollback(point);connection.releaseSavepoint(point);
            if(receipts!=count(jdbc,"SELECT COUNT(*) FROM pbac_source_authorization_receipt")
                ||releases!=count(jdbc,"SELECT COUNT(*) FROM pbac_policy_release")
                ||epoch!=count(jdbc,"SELECT epoch FROM pbac_policy_head WHERE id=1"))throw new IllegalStateException("Transition rollback incomplete");
            requireCounts(jdbc,review);
            for(var expected:review.path("changes"))plan(jdbc,expected);
            apply(jdbc,plans,epoch,next,nextDocument,review);
        }catch(Exception e){throw new CustomChangeException("Legacy TOTP convergence refused",e);}
    }
    private record Plan(long id,String condition,long revision,Scope scope,String action,String resource,JdbcSourceAuthorizationStore.Prior prior) {}
    private static Plan plan(JdbcTemplate jdbc,JsonNode expected) throws Exception {
        long id=expected.path("sourceId").asLong();
        var row=jdbc.queryForMap("SELECT a.*,c.condition_document native_document,c.revision native_revision,rp.role_id FROM pbac_source_authorization a JOIN pbac_grant_condition c ON c.role_permission_id=a.role_permission_id JOIN role_permission rp ON rp.id=a.role_permission_id WHERE a.role_permission_id=? FOR UPDATE",id);
        if(!expected.path("receiptId").asText().equals(row.get("receipt_id"))
            ||!expected.path("action").asText().equals(row.get("action"))
            ||expected.path("roleId").asLong()!=number(row,"role_id")
            ||expected.path("revision").asLong()!=number(row,"native_revision")
            ||expected.path("bindingGeneration").asLong()!=number(row,"binding_generation")
            ||expected.path("conditionGeneration").asLong()!=number(row,"condition_generation")
            ||!expected.path("authorizationSha256").asText().equals(sha(row.get("authorization_document").toString().getBytes(StandardCharsets.UTF_8)))
            ||!expected.path("conditionSha256").asText().equals(sha(row.get("native_document").toString().getBytes(StandardCharsets.UTF_8))))throw new IllegalStateException("Reviewed source drift: "+id);
        var scope=new Scope(ScopeKind.valueOf(row.get("scope_kind").toString()),row.get("scope_id").toString());
        String action=row.get("action").toString(),resource=row.get("resource_type").toString();
        var prior=JdbcSourceAuthorizationStore.current(jdbc,id,scope,action,resource);
        var updated=transform(prior.authorization());
        var condition=strip(CODEC.decodeCondition(row.get("native_document").toString().getBytes(StandardCharsets.UTF_8)));
        String document=new String(CODEC.encodeCondition(condition),StandardCharsets.UTF_8);
        if(updated.equals(prior.authorization())&&condition.equals(CODEC.decodeCondition(row.get("native_document").toString().getBytes(StandardCharsets.UTF_8))))throw new IllegalStateException("Reviewed source contains no legacy requirement");
        return new Plan(id,document,number(row,"native_revision"),scope,action,resource,new JdbcSourceAuthorizationStore.Prior(prior.receiptId(),updated));
    }
    private static void apply(JdbcTemplate jdbc,List<Plan> plans,long epoch,long next,byte[] document,JsonNode review)throws Exception {
        var evidence=new ArrayList<Map<String,Object>>();
        for(var plan:plans) {
            String old=jdbc.queryForObject("SELECT condition_document FROM pbac_grant_condition WHERE role_permission_id=? FOR UPDATE",String.class,plan.id());
            if(!Objects.equals(CODEC.decodeCondition(old.getBytes(StandardCharsets.UTF_8)),CODEC.decodeCondition(plan.condition().getBytes(StandardCharsets.UTF_8)))) {
                if(jdbc.update("UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=? AND revision=?",plan.condition(),plan.id(),plan.revision())!=1)throw new IllegalStateException("Condition CAS failed");
            }
            String command=UUID.nameUUIDFromBytes((ID+":"+plan.id()).getBytes(StandardCharsets.UTF_8)).toString();
            JdbcSourceAuthorizationStore.activate(jdbc,FrozenOperationConfiguration.registry(),plan.id(),plan.scope(),plan.action(),plan.resource(),plan.prior(),command,next,LocalDateTime.now(java.time.ZoneOffset.UTC));
            var current=JdbcSourceAuthorizationStore.current(jdbc,plan.id(),plan.scope(),plan.action(),plan.resource());
            if(current.authorization().allowPolicies().stream().anyMatch(p->references(p.condition())))throw new IllegalStateException("Legacy authorization condition remains");
            evidence.add(Map.of("sourceId",plan.id(),"action",plan.action(),"previousReceipt",plan.prior().receiptId(),"receipt",current.receiptId()));
        }
        if(jdbc.update("INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(?,?,?,?)",next,document,sha(document),"migration:"+ID)!=1)throw new IllegalStateException("Version signal insert failed");
        if(jdbc.update("UPDATE pbac_policy_head SET epoch=? WHERE id=1 AND epoch=?",next,epoch)!=1)throw new IllegalStateException("Version CAS failed");
        requireCounts(jdbc,review);
        String receipt=JSON.writeValueAsString(Map.of("operatorId",1481,"authorization","user-request-20261031-legacy-totp-resource-security","baseEpoch",epoch,"resultEpoch",next,"resourceVerificationConfigurationUnchanged",true,"rollbackRehearsal",true,"changes",evidence));
        if(jdbc.update("INSERT INTO pbac_verification_convergence_receipt(id,database_name,server_uuid,base_epoch,result_epoch,receipt_document,receipt_sha256) VALUES(?,?,?,?,?,?,?)",ID,review.path("database").asText(),review.path("serverUuid").asText(),epoch,next,receipt,sha(receipt.getBytes(StandardCharsets.UTF_8)))!=1)throw new IllegalStateException("Transition receipt insert failed");
    }
    private static void requireCounts(JdbcTemplate jdbc,JsonNode review) {
        if(count(jdbc,"SELECT COUNT(*) FROM pbac_source_authorization")!=review.path("activeSourceCount").asLong()
            ||count(jdbc,"SELECT COUNT(*) FROM pbac_grant_condition c LEFT JOIN pbac_source_authorization a ON a.role_permission_id=c.role_permission_id WHERE a.role_permission_id IS NULL")!=review.path("inactiveSourceCount").asLong())throw new IllegalStateException("Source inventory changed; no implicit activation");
    }
    private static long count(JdbcTemplate jdbc,String sql){return Objects.requireNonNull(jdbc.queryForObject(sql,Long.class));}
    private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    @Override public String getConfirmationMessage(){return "Reviewed legacy TOTP requirements removed from current authorization; resource configuration alone controls secondary verification";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
