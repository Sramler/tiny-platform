package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;

/** One reviewed forward migration. Existing grants and historical releases are never rewritten. */
public final class SourceAuthorizationMigration implements CustomTaskChange {
    private static final PolicyReleaseCodec CODEC = new PolicyReleaseCodec();
    private static final String SERVER = "dc67ad14-9914-11f0-8286-9863279b9310";
    private static final String RELEASE = "1a9c16d836f1fffe36438e732621e63454900307365a9e4689b9ca83942a894e";
    private static final String INVENTORY = "786ddd090a2db1b1a343c056ad971d0a8716f319ca3588a2d5a852ce93e1ad8e";
    private static final String FIRST_RECEIPT = "a8f7cb8d4351842b7dd1cdaf4ae893a0f0cb518dfabed37eafe8347c964918d5";
    private static final Set<String> ADDITIONAL_ROLE_POLICIES=Set.of(
        "initial-platform-user-create-1481",
        "initial-role-reviewer-3289-platform:role:approval:list",
        "initial-role-reviewer-3289-platform:role:approval:approve",
        "initial-role-reviewer-3289-platform:role:delegation:grant",
        "initial-role-reviewer-3289-platform:role:delegation:revoke",
        "initial-role-reviewer-3289-platform:role:approval:reject",
        "platform-user-eligibility-delete",
        "account-administration-1481-platform-identity-read",
        "account-administration-1481-platform-identity-update",
        "account-administration-1481-platform-identity-password-read",
        "account-administration-1481-platform-identity-password-reset",
        "account-soft-delete-1481-target-3295");
    private static final String SOURCE_SQL = "SELECT rp.id,rp.role_id,rp.permission_id,COALESCE(rp.tenant_id,0),p.permission_code,c.condition_document,c.revision,b.generation,g.generation FROM pbac_grant_condition c JOIN role_permission rp ON rp.id=c.role_permission_id JOIN permission p ON p.id=rp.permission_id JOIN pbac_authorization_source_revision b ON b.source_kind='ROLE_PERMISSION' AND b.source_id=rp.id JOIN pbac_authorization_source_revision g ON g.source_kind='CONDITION' AND g.source_id=rp.id ORDER BY rp.id FOR UPDATE";
    record Source(long id,long role,long permission,long owner,String action,String condition,long revision,long bindingGeneration,long conditionGeneration) {
        Scope scope() { return new Scope(owner==0?ScopeKind.PLATFORM:ScopeKind.TENANT,owner==0?"platform":Long.toString(owner)); }
        String snapshotLine() { return String.join("\u001f",Long.toString(id),Long.toString(role),Long.toString(permission),Long.toString(owner),action,condition,Long.toString(revision),Long.toString(bindingGeneration),Long.toString(conditionGeneration))+"\n"; }
    }
    record Activation(Source source,String resource,SourceAuthorization authorization,String kind,String provenance) {}

    /** Keep the full old action-wide union, not only the policy originally generated for this source. */
    static Optional<Activation> plan(Source source,PolicyRelease release,boolean reviewedNative) {
        var allows=release.policies().stream().filter(p->p.effect()==Effect.ALLOW && p.scope().equals(source.scope()) && p.action().equals(source.action())).toList();
        String id="migration:source-authorization:13:"+source.id();
        if(reviewedNative) {
            boolean view=source.id()==52150 && source.permission()==20721 && source.action().equals("access:api-endpoint:view");
            boolean requirements=source.id()==52151 && source.permission()==20745 && source.action().equals("access:api-endpoint:requirements:view");
            if(!(view||requirements) || source.role()!=1040 || source.owner()!=0 || source.revision()!=0 || source.bindingGeneration()!=1 || source.conditionGeneration()!=1 || !CODEC.decodeCondition(source.condition().getBytes(StandardCharsets.UTF_8)).equals(new Constant(true)) || !allows.isEmpty())
                throw new IllegalStateException("Reviewed native source baseline changed");
            return Optional.of(new Activation(source,view?"api-endpoint":"api-endpoint-requirement",new SourceAuthorization(id,source.scope(),source.action(),view?"api-endpoint":"api-endpoint-requirement",List.of()),"NATIVE_COMMAND",view?"d178f5d4-21d5-3503-9b2f-1725aaa7c39c":"73816bdf-4e65-33b9-8a71-32341255f11b"));
        }
        if(allows.isEmpty())return Optional.empty(); // Unreviewed sources do not become effective by migration.
        var resources=allows.stream().map(Policy::resourceType).distinct().toList();
        if(resources.size()!=1)throw new IllegalStateException("Ambiguous action resource type");
        return Optional.of(new Activation(source,resources.getFirst(),new SourceAuthorization(id,source.scope(),source.action(),resources.getFirst(),allows),"LEGACY_INTERSECTION","release:13:"+RELEASE));
    }

    @Override public void execute(Database database)throws CustomChangeException {
        try {
            Connection c=((JdbcConnection)database.getConnection()).getUnderlyingConnection();
            if(c.getAutoCommit())throw new IllegalStateException("Transactional migration required");
            long epoch=number(c,"SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE");
            if(epoch==0)return; // No historical published allowance: leave every old source inactive.
            String db=text(c,"SELECT DATABASE()"),server=text(c,"SELECT @@server_uuid");
            if(!db.equals("tiny_web") || !server.equals(SERVER) || epoch!=13)throw new IllegalStateException("Unreviewed authorization migration target or release");
            if(number(c,"SELECT COUNT(*) FROM pbac_source_authorization")!=0 || number(c,"SELECT COUNT(*) FROM pbac_source_authorization_receipt")!=0 || number(c,"SELECT COUNT(*) FROM pbac_source_authorization_migration")!=0)throw new IllegalStateException("Authorization migration already has data");
            byte[] document;String digest;
            try(var s=c.prepareStatement("SELECT document,digest FROM pbac_policy_release WHERE epoch=? FOR SHARE")) {s.setLong(1,epoch);try(var r=s.executeQuery()){if(!r.next())throw new IllegalStateException("Missing release");document=r.getBytes(1);digest=r.getString(2);}}
            if(!RELEASE.equals(digest)||!sha(document).equals(digest))throw new IllegalStateException("Reviewed release changed");
            if(!FIRST_RECEIPT.equals(text(c,"SELECT SHA2(audit_document,256) FROM pbac_first_policy_intent WHERE command_id='22fe7ce9-b5b9-45c9-b545-539a5eee6a22' FOR SHARE")))throw new IllegalStateException("First publication provenance changed");
            PolicyRelease release=CODEC.decode(document);
            Set<String> retired=new TreeSet<>();
            try(var s=c.createStatement();var r=s.executeQuery("SELECT capability.policy_id FROM pbac_first_policy_intent i JOIN JSON_TABLE(i.audit_document,'$.reviewedIntent.reviewedCapabilities[*]' COLUMNS(policy_id VARCHAR(160) PATH '$.policyId',source_kind VARCHAR(32) PATH '$.sourceKind')) capability WHERE i.command_id='22fe7ce9-b5b9-45c9-b545-539a5eee6a22' AND capability.source_kind='USER'")) {while(r.next())if(!retired.add(r.getString(1)))throw new IllegalStateException("Duplicate original policy provenance");}
            if(retired.size()!=479)throw new IllegalStateException("Reviewed role policy provenance count changed");
            retired.addAll(ADDITIONAL_ROLE_POLICIES);
            PolicyRelease next=retire(release,retired);
            verifyNoWorkloadOverlap(c,release,retired);
            byte[] nextDocument=CODEC.encode(next);String nextDigest=sha(nextDocument);
            String retiredDigest=sha((String.join("\n",retired)+"\n").getBytes(StandardCharsets.UTF_8));
            var sources=new ArrayList<Source>();
            try(var s=c.createStatement();var r=s.executeQuery(SOURCE_SQL)){while(r.next())sources.add(new Source(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4),r.getString(5),r.getString(6),r.getLong(7),r.getLong(8),r.getLong(9)));}
            var inventory=MessageDigest.getInstance("SHA-256");for(var source:sources)inventory.update(source.snapshotLine().getBytes(StandardCharsets.UTF_8));
            if(sources.size()!=933 || !INVENTORY.equals(HexFormat.of().formatHex(inventory.digest())))throw new IllegalStateException("Reviewed current source inventory changed");
            verifyNativeReceipt(c,52150,20721,"d178f5d4-21d5-3503-9b2f-1725aaa7c39c","e8685ab8a71aa5579a5c6263dbe75f8244329a63f351c7a4c92af8ea470ee18b");
            verifyNativeReceipt(c,52151,20745,"73816bdf-4e65-33b9-8a71-32341255f11b","6b6678225effb55a6f6e1d78ce590ec08ddf27cf3cafe2782ee67529f6f9cea0");
            var activations=new ArrayList<Activation>();
            for(var source:sources)plan(source,release,source.id()==52150||source.id()==52151).ifPresent(activations::add);
            if(activations.size()!=868)throw new IllegalStateException("Reviewed active source count changed");
            StringBuilder mapping=new StringBuilder("{\"schemaVersion\":1,\"baseEpoch\":13,\"resultEpoch\":14,\"historicalReleaseRetained\":true,\"inactiveSourceCount\":65,\"sources\":[");
            boolean first=true;
            for(var activation:activations) {
                byte[] encoded=CODEC.encodeSourceAuthorization(activation.authorization());String encodedText=new String(encoded,StandardCharsets.UTF_8),hash=sha(encoded);
                insert(c,activation,encodedText,hash);
                if(!first)mapping.append(',');first=false;
                mapping.append("{\"sourceId\":").append(activation.source().id()).append(",\"authorizationSha256\":\"").append(hash).append("\",\"kind\":\"").append(activation.kind()).append("\"}");
            }
            mapping.append("],\"retiredPolicyIds\":[");
            first=true;for(String id:retired){if(!first)mapping.append(',');first=false;mapping.append('"').append(id).append('"');}
            mapping.append("],\"retainedPolicyCount\":105,\"originalReleaseSha256\":\"").append(RELEASE).append("\",\"retainedReleaseSha256\":\"").append(nextDigest).append("\",\"retiredPolicyIdsSha256\":\"").append(retiredDigest).append("\"}");String receipt=mapping.toString();
            try(var s=c.prepareStatement("INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(14,?,?, 'migration:479-source-authorization')")){s.setBytes(1,nextDocument);s.setString(2,nextDigest);if(s.executeUpdate()!=1)throw new IllegalStateException("Release insert failed");}
            try(var s=c.prepareStatement("UPDATE pbac_policy_head SET epoch=14 WHERE id=1 AND epoch=13")){if(s.executeUpdate()!=1)throw new IllegalStateException("Policy head CAS failed");}
            try(var s=c.prepareStatement("INSERT INTO pbac_source_authorization_migration(id,database_name,server_uuid,base_epoch,base_digest,result_epoch,result_digest,retired_policy_ids_sha256,source_inventory_sha256,source_count,activated_count,native_count,receipt_document,receipt_sha256,created_at) VALUES(1,?,?,13,?,14,?,?,?,933,868,2,?,?,UTC_TIMESTAMP(6))")) {
                s.setString(1,db);s.setString(2,server);s.setString(3,RELEASE);s.setString(4,nextDigest);s.setString(5,retiredDigest);s.setString(6,INVENTORY);s.setString(7,receipt);s.setString(8,sha(receipt.getBytes(StandardCharsets.UTF_8)));s.executeUpdate();
            }
        }catch(Exception e){throw new CustomChangeException("Source authorization migration refused",e);}
    }
    static PolicyRelease retire(PolicyRelease release,Set<String> retired) {
        if(release.epoch()!=13 || retired.size()!=491)throw new IllegalStateException("Unreviewed retirement baseline");
        Set<String> found=new HashSet<>();var retained=new ArrayList<Policy>();
        for(var policy:release.policies()) {
            if(retired.contains(policy.id())) {
                if(policy.effect()!=Effect.ALLOW || !found.add(policy.id()))throw new IllegalStateException("Only uniquely proven role allows can retire");
            } else retained.add(policy);
        }
        if(!found.equals(retired) || retained.size()!=105)throw new IllegalStateException("Incomplete retirement mapping");
        return new PolicyRelease(14,retained,release.platformConstraints());
    }
    private static void verifyNoWorkloadOverlap(Connection c,PolicyRelease release,Set<String> retired)throws SQLException {
        // TrustedRiskFactsPort.SubjectBinding admits humans as positive decimal IDs and services
        // exclusively as workload:<registered-id>; JdbcDelegationCurrentAuthority builds that prefix.
        // Thus these exact numeric SUBJECT.id equalities cannot match a service. Unbounded reviewed policies
        // require absence of a current workload action; otherwise an independent service review is required.
        for(var policy:release.policies()) {
            if(!retired.contains(policy.id()) || humanBound(policy.condition()))continue;
            try(var s=c.prepareStatement("SELECT COUNT(*) FROM pbac_workload_grant WHERE scope_type=? AND COALESCE(CAST(scope_id AS CHAR),'platform')=? AND action=? FOR SHARE")) {
                s.setString(1,policy.scope().kind().name());s.setString(2,policy.scope().id());s.setString(3,policy.action());try(var r=s.executeQuery()){if(!r.next()||r.getLong(1)!=0)throw new IllegalStateException("Retired human policy has an independent workload consumer");}
            }
        }
    }
    static boolean humanBound(Condition condition) {
        if(condition instanceof Equal e)return e.attribute().equals(new Attribute(Namespace.SUBJECT,"id")) && e.expected() instanceof Text text && text.value().matches("[1-9][0-9]*");
        if(condition instanceof All all)return all.conditions().stream().anyMatch(SourceAuthorizationMigration::humanBound);
        if(condition instanceof Any any)return !any.conditions().isEmpty() && any.conditions().stream().allMatch(SourceAuthorizationMigration::humanBound);
        return false;
    }
    private static void verifyNativeReceipt(Connection c,long binding,long permission,String command,String payload)throws SQLException {
        try(var s=c.prepareStatement("SELECT COUNT(*) FROM pbac_grant_condition_receipt WHERE command_id=? AND subject_id=1481 AND scope_owner_id=0 AND role_id=1040 AND permission_id=? AND role_permission_id=? AND result_revision=0 AND result_generation=1 AND payload_hash=? FOR SHARE")) {
            s.setString(1,command);s.setLong(2,permission);s.setLong(3,binding);s.setString(4,payload);try(var r=s.executeQuery()){if(!r.next()||r.getLong(1)!=1)throw new IllegalStateException("Explicit formal grant receipt missing");}
        }
    }
    private static void insert(Connection c,Activation a,String document,String hash)throws Exception {
        String columns="receipt_id,role_permission_id,binding_generation,condition_generation,condition_revision,condition_sha256,scope_kind,scope_id,action,resource_type,authorization_document,authorization_sha256,activated_epoch,provenance_kind,provenance_id,created_at";
        for(String table:List.of("pbac_source_authorization_receipt","pbac_source_authorization")) {
            try(var s=c.prepareStatement("INSERT INTO "+table+"("+columns+") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,14,?,?,UTC_TIMESTAMP(6))")) {
                Source v=a.source();s.setString(1,a.authorization().id());s.setLong(2,v.id());s.setLong(3,v.bindingGeneration());s.setLong(4,v.conditionGeneration());s.setLong(5,v.revision());s.setString(6,sha(v.condition().getBytes(StandardCharsets.UTF_8)));s.setString(7,v.scope().kind().name());s.setString(8,v.scope().id());s.setString(9,v.action());s.setString(10,a.resource());s.setString(11,document);s.setString(12,hash);s.setString(13,a.kind());s.setString(14,a.provenance());if(s.executeUpdate()!=1)throw new IllegalStateException("Activation insert failed");
            }
        }
    }
    private static long number(Connection c,String sql)throws SQLException {try(var s=c.createStatement();var r=s.executeQuery(sql)){if(!r.next())throw new IllegalStateException("Expected scalar");return r.getLong(1);}}
    private static String text(Connection c,String sql)throws SQLException {try(var s=c.createStatement();var r=s.executeQuery(sql)){if(!r.next())throw new IllegalStateException("Expected scalar");return r.getString(1);}}
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    @Override public String getConfirmationMessage(){return "Reviewed role sources have generation-bound effective authorization; historical policies and unmapped inactive sources retained";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
