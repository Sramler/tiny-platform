import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Explicit local installation correction; not an HTTP endpoint or recurring bootstrap. */
public final class PlatformInitialRoleTransition {
    static final Path SOURCE=Path.of("scripts/platform/bootstrap/PlatformInitialRoleTransition.java");
    record Plan(String commandId,long subject,String username,long sourceRole,long targetRole,
        String operator,String ticket,String serverUuid,String stateDigest,String runtimeDigest,
        long policyEpoch,String policyDigest,Instant expiresAt) {}
    record Source(long id,long permission,String action,String document,long revision) {}
    static final com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec CODEC=PlatformUserCreateInitialization.CODEC;
    static final tools.jackson.databind.json.JsonMapper JSON=PlatformUserCreateInitialization.JSON;
    public static void main(String[] args)throws Exception {
        if(args.length<2||!Set.of("prepare","verify-rollback","apply").contains(args[0]))
            throw new IllegalArgumentException("prepare PLAN SUBJECT USERNAME SOURCE_ROLE TARGET_ROLE OPERATOR TICKET | verify-rollback PLAN | apply PLAN");
        Path path=Path.of(args[1]);
        try(Connection c=DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/tiny_web?serverTimezone=UTC&useSSL=false",
            Objects.requireNonNullElse(System.getenv("DB_USER"),"root"),Objects.requireNonNull(System.getenv("DB_PASSWORD")))) {
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);c.setAutoCommit(false);
            try {
                if(!"1".equals(q(c,"SELECT GET_LOCK('pbac.initial-role-transition',0)")))throw new IllegalStateException("Concurrent transition");
                PlatformUserCreateInitialization.fence(c);
                Plan plan;
                if(args[0].equals("prepare")) {
                    if(args.length!=8||Files.exists(path))throw new IllegalArgumentException("New plan and explicit identities required");
                    long subject=Long.parseLong(args[2]),from=Long.parseLong(args[4]),to=Long.parseLong(args[5]);
                    PlatformUserCreateInitialization.text(args[3],100);PlatformUserCreateInitialization.text(args[6],100);PlatformUserCreateInitialization.text(args[7],200);
                    validateState(c,subject,args[3],from,to);
                    var active=PlatformUserCreateInitialization.active(c);
                    plan=new Plan(UUID.randomUUID().toString(),subject,args[3],from,to,args[6],args[7],q(c,"SELECT @@server_uuid"),snapshot(c,subject,from,to),runtime(),active.epoch(),active.digest(),Instant.now().plusSeconds(1800));
                    Files.createFile(path,java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
                    Files.write(path,JSON.writeValueAsBytes(plan));c.rollback();System.out.println("Prepared explicit subject-bound role transition");return;
                }
                plan=JSON.readValue(Files.readAllBytes(path),Plan.class);
                if(!UUID.fromString(plan.commandId()).toString().equals(plan.commandId())||!Instant.now().isBefore(plan.expiresAt())
                    ||plan.expiresAt().isAfter(Instant.now().plusSeconds(1800))||!plan.serverUuid().equals(q(c,"SELECT @@server_uuid"))
                    ||!"tiny_web".equals(q(c,"SELECT DATABASE()"))||!runtime().equals(plan.runtimeDigest()))throw new IllegalStateException("Wrong target, stale plan or changed runtime");
                validateState(c,plan.subject(),plan.username(),plan.sourceRole(),plan.targetRole());
                if(!snapshot(c,plan.subject(),plan.sourceRole(),plan.targetRole()).equals(plan.stateDigest()))throw new IllegalStateException("Source state drift");
                var active=PlatformUserCreateInitialization.active(c);
                if(active.epoch()!=plan.policyEpoch()||!active.digest().equals(plan.policyDigest()))throw new IllegalStateException("Policy drift");
                var previous=Long.parseLong(q(c,"SELECT id FROM role_assignment WHERE principal_id=? AND principal_type='USER' AND role_id=? AND scope_type='PLATFORM' AND tenant_id IS NULL AND scope_id IS NULL AND status='ACTIVE' AND start_time<=NOW() AND end_time IS NULL FOR UPDATE",plan.subject(),plan.sourceRole()));
                var targets=new HashMap<Long,Source>();for(var s:sources(c,plan.targetRole()))targets.put(s.permission(),s);
                var mapping=new ArrayList<Map<String,Object>>();
                for(var source:sources(c,plan.sourceRole())) {
                    Source target=targets.get(source.permission());
                    Condition addition=restricted(plan.subject(),CODEC.decodeCondition(source.document().getBytes(StandardCharsets.UTF_8)));
                    Condition merged=target==null?addition:new Any(List.of(CODEC.decodeCondition(target.document().getBytes(StandardCharsets.UTF_8)),addition));
                    PlatformUserCreateInitialization.registry(c).requireAction(source.action()).attributeSchema().validate(merged);
                    String document=new String(CODEC.encodeCondition(merged),StandardCharsets.UTF_8);
                    long targetId;
                    if(target==null) {
                        targetId=PlatformUserCreateInitialization.insert(c,"INSERT INTO role_permission(role_id,permission_id,tenant_id,created_by) VALUES(?,?,NULL,NULL)",plan.targetRole(),source.permission());
                        PlatformUserCreateInitialization.requireLegacySourceModel(c);
                        u(c,"INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,1)",targetId,document);
                    } else {
                        PlatformUserCreateInitialization.requireLegacySourceModel(c);
                        targetId=target.id();u(c,"UPDATE pbac_grant_condition SET condition_document=?,revision=revision+1 WHERE role_permission_id=? AND revision=?",document,targetId,target.revision());
                    }
                    mapping.add(Map.of("sourceId",source.id(),"targetId",targetId,"permissionId",source.permission(),"sourceConditionSha256",sha(source.document()),"targetConditionSha256",sha(document)));
                }
                long next=PlatformUserCreateInitialization.insert(c,"INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_by,granted_at) VALUES('USER',?,?,NULL,'PLATFORM',NULL,'ACTIVE',NOW(),NULL,NULL,NOW())",plan.subject(),plan.targetRole());
                u(c,"UPDATE role_assignment SET status='REVOKED',end_time=NOW() WHERE id=? AND status='ACTIVE' AND end_time IS NULL",previous);
                u(c,"INSERT INTO pbac_initial_role_transition(subject_id,command_id,operator_identity,ticket,server_uuid,plan_sha256,source_role_id,target_role_id,source_assignment_id,target_assignment_id,policy_epoch,policy_digest,result_document) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    plan.subject(),plan.commandId(),plan.operator(),plan.ticket(),plan.serverUuid(),sha(new String(Files.readAllBytes(path),StandardCharsets.UTF_8)),plan.sourceRole(),plan.targetRole(),previous,next,active.epoch(),active.digest(),JSON.writeValueAsString(mapping));
                u(c,"UPDATE `user` SET builtin=TRUE WHERE id=?",plan.subject());
                PlatformUserCreateInitialization.fence(c);
                if(args[0].equals("verify-rollback")) {
                    c.rollback();if(!snapshot(c,plan.subject(),plan.sourceRole(),plan.targetRole()).equals(plan.stateDigest())||!q(c,"SELECT COUNT(*) FROM pbac_initial_role_transition WHERE subject_id=?",plan.subject()).equals("0"))throw new IllegalStateException("Rollback mismatch");
                    c.rollback();System.out.println("PASS: role sources, bindings and receipt rolled back together; mappings="+mapping.size());
                } else {c.commit();System.out.println("APPLIED: subject="+plan.subject()+", oldAssignment="+previous+", newAssignment="+next+", mappings="+mapping.size()+", policy unchanged="+active.epoch());}
            } catch(Exception e){c.rollback();throw e;}
        }
    }
    static Condition restricted(long subject,Condition original) {return new All(List.of(new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new Text(Long.toString(subject))),original));}
    static void validateState(Connection c,long subject,String username,long from,long to)throws Exception {
        if(subject<=0||from<=0||to<=0||from==to)throw new IllegalArgumentException("Explicit distinct roles required");
        if(!q(c,"SELECT COUNT(*) FROM pbac_initial_role_transition WHERE subject_id=?",subject).equals("0"))throw new IllegalStateException("Transition permanently closed");
        if(!q(c,"SELECT username FROM user WHERE id=? AND enabled=1 AND account_non_expired=1 AND account_non_locked=1 AND credentials_non_expired=1 FOR UPDATE",subject).equals(username)
            ||!q(c,"SELECT status FROM platform_user_profile WHERE user_id=? FOR UPDATE",subject).equals("ACTIVE"))throw new IllegalStateException("Inactive or wrong subject");
        for(long role:List.of(from,to)) {
            String expected=role==from?"ROLE_PLATFORM_ADMIN":"ROLE_SUPER_ADMIN";
            if(!q(c,"SELECT code FROM role WHERE id=? AND tenant_id IS NULL AND role_level='PLATFORM' AND enabled=1 FOR UPDATE",role).equals(expected))throw new IllegalStateException("Wrong role");
        }
        PlatformUserCreateInitialization.subject(c,subject,from);
        if(!q(c,"SELECT COUNT(*) FROM role_assignment WHERE principal_id=? AND role_id=? AND scope_type='PLATFORM'",subject,to).equals("0"))throw new IllegalStateException("Existing target history requires manual reconciliation");
        // This bounded transition rejects affected RBAC3 constraints rather than silently bypassing them.
        for(String sql:List.of("SELECT COUNT(*) FROM role_hierarchy WHERE tenant_id IS NULL AND (child_role_id IN (?,?) OR parent_role_id IN (?,?))",
            "SELECT COUNT(*) FROM role_mutex WHERE tenant_id IS NULL AND (left_role_id IN (?,?) OR right_role_id IN (?,?))",
            "SELECT COUNT(*) FROM role_prerequisite WHERE tenant_id IS NULL AND (role_id IN (?,?) OR required_role_id IN (?,?))"))
            if(!q(c,sql,from,to,from,to).equals("0"))throw new IllegalStateException("Affected role constraint requires explicit migration");
        if(!q(c,"SELECT COUNT(*) FROM role_cardinality WHERE tenant_id IS NULL AND role_id IN (?,?)",from,to).equals("0"))throw new IllegalStateException("Affected cardinality constraint");
        for(long role:List.of(from,to)) {
            var rows=sources(c,role);if(rows.isEmpty())throw new IllegalStateException("Empty role sources");
            for(var row:rows)PlatformUserCreateInitialization.registry(c).requireAction(row.action()).attributeSchema().validate(restricted(subject,CODEC.decodeCondition(row.document().getBytes(StandardCharsets.UTF_8))));
        }
    }
    static List<Source> sources(Connection c,long role)throws Exception {
        var result=new ArrayList<Source>();
        try(var s=PlatformUserCreateInitialization.statement(c,"SELECT rp.id,rp.permission_id,p.permission_code,g.condition_document,g.revision FROM role_permission rp JOIN permission p ON p.id=rp.permission_id LEFT JOIN pbac_grant_condition g ON g.role_permission_id=rp.id WHERE rp.role_id=? AND rp.tenant_id IS NULL ORDER BY rp.id FOR UPDATE",role);var r=s.executeQuery()) {
            while(r.next()){if(r.getString(4)==null)throw new IllegalStateException("Missing explicit condition");result.add(new Source(r.getLong(1),r.getLong(2),r.getString(3),r.getString(4),r.getLong(5)));}
        }return result;
    }
    static String snapshot(Connection c,long subject,long from,long to)throws Exception {
        var data=new ArrayList<Object>();data.add(sources(c,from));data.add(sources(c,to));
        for(String sql:List.of("SELECT builtin FROM `user` WHERE id="+subject+" FOR UPDATE","SELECT * FROM role_assignment WHERE principal_id="+subject+" ORDER BY id FOR UPDATE","SELECT * FROM role WHERE id IN ("+from+","+to+") ORDER BY id FOR UPDATE"))
            try(var s=PlatformUserCreateInitialization.statement(c,sql);var r=s.executeQuery()){while(r.next()){var row=new ArrayList<String>();for(int i=1;i<=r.getMetaData().getColumnCount();i++)row.add(r.getString(i));data.add(row);}}
        return sha(JSON.writeValueAsString(data));
    }
    static String runtime()throws Exception{return sha(PlatformUserCreateInitialization.runtimeDigest()+sha(Files.readString(SOURCE)));}
    static String sha(String value)throws Exception{return PlatformUserCreateInitialization.sha(value.getBytes(StandardCharsets.UTF_8));}
    static String q(Connection c,String sql,Object...args)throws SQLException{return PlatformUserCreateInitialization.scalar(c,sql,args);}
    static void u(Connection c,String sql,Object...args)throws SQLException{PlatformUserCreateInitialization.update(c,sql,args);}
}
