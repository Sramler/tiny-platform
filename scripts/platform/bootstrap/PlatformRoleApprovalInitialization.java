import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.sql.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** Local installation authority for a named independent reviewer. Never a runtime endpoint.
 * Sources enforce current platform governance boundaries and independent recent authentication.
 * Does not create approvals, bind beneficiary roles, or manufacture authentication factors.
 */
public final class PlatformRoleApprovalInitialization {
    static final String KEY="PLATFORM_ROLE_REVIEWER", ROLE="ROLE_PLATFORM_GOVERNANCE_REVIEWER";
    static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    static final List<String> SELF=List.of("platform:self:profile:read","platform:self:credential:read",
        "platform:self:totp:read","platform:self:totp:setup","platform:self:totp:activate","platform:self:totp:revoke");
    public record Plan(String commandId,String operator,String ticket,String serverUuid,long reviewer,
        long menu,long epoch,String baseDigest,String snapshot,String runtimeDigest,String candidateDigest,Instant expiresAt) {}
    record Entitlement(String action,String resource,Condition condition) {}
    static final com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec CODEC=PlatformUserCreateInitialization.CODEC;
    static Condition eq(Attribute a,long id){return new Equal(a,new Text(Long.toString(id)));}
    static Condition eq(Attribute a,String value){return new Equal(a,new Text(value));}
    static List<Entitlement> entries(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,Plan p){
        var result=new ArrayList<Entitlement>();
        result.add(new Entitlement("platform:role:approval:list","role-assignment-request-queue",PlatformGovernanceReviewConditions.independent()));
        // Independent reviewer authorization is distinct from resource-configured secondary verification.
        Condition write=PlatformGovernanceReviewConditions.write();
        result.add(new Entitlement("platform:role:approval:approve",("role-assignment-request"),write));
        result.add(new Entitlement("platform:role:approval:reject",("role-assignment-request"),write));
        result.add(new Entitlement("platform:role:delegation:grant","role",write));
        result.add(new Entitlement("platform:role:delegation:revoke","role",write));
        var ids=List.of(p.menu(),310L,315L,317L);
        result.add(new Entitlement(((registry).requireExecutionPoints(Set.of("menu.navigation.structural","menu.navigation.tree")).action()),("menu-navigation"),new All(List.of(
            eq((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),p.reviewer()),new Any(ids.stream().map(id->eq((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),id)).toList())))));
        for(String action:SELF){
            var conditions=new ArrayList<Condition>(List.of(eq((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),p.reviewer()),
                new Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId"))),
                new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")),new Flag(true)),eq((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"scopeType")),"PLATFORM"),
                eq((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"tenantId")),"PLATFORM")));
            if(!action.equals("platform:self:profile:read"))conditions.add(eq((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialRealm")),"GLOBAL"));
            result.add(new Entitlement(action,("native-identity"),new All(conditions)));
        }
        return List.copyOf(result);
    }
    static PolicyRelease candidate(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,PlatformUserCreateInitialization.Active active,Plan p){
        var policies=new ArrayList<>(active.release().policies());
        for(var e:entries(registry,p))policies.add(new Policy("initial-role-reviewer-"+p.reviewer()+"-"+e.action(),SCOPE,e.action(),e.resource(),Effect.ALLOW,e.condition(),Set.of()));
        var r=new PolicyRelease(Math.addExact(active.epoch(),1),policies,active.release().platformConstraints());
        r.compile(registry,Set.of());return r;
    }
    public static void main(String[] args)throws Exception {
        if(args.length<2||!Set.of("prepare","verify-rollback","apply").contains(args[0]))throw new IllegalArgumentException("prepare PLAN REVIEWER OPERATOR TICKET | verify-rollback PLAN | apply PLAN");
        Path file=Path.of(args[1]);
        try(Connection c=DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/tiny_web?serverTimezone=UTC&useSSL=false",System.getenv().getOrDefault("DB_USER","root"),Objects.requireNonNull(System.getenv("DB_PASSWORD")))){
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            if(!"1".equals(scalar(c,"SELECT GET_LOCK('pbac.initial-role-reviewer',0)")))throw new IllegalStateException("Concurrent initialization");
            c.setAutoCommit(false);
            try {
                PlatformUserCreateInitialization.fence(c);
                open(c);
                var active=PlatformUserCreateInitialization.active(c);
                if(args[0].equals("prepare")){
                    if(args.length!=5||Files.exists(file))throw new IllegalArgumentException("Exact explicit arguments and new plan path required");
                    var p=new Plan(UUID.randomUUID().toString(),args[3],args[4],scalar(c,"SELECT @@server_uuid"),Long.parseLong(args[2]),
                        Long.parseLong(scalar(c,"SELECT id FROM menu WHERE tenant_id IS NULL AND path='/platform/role-assignment-requests' AND enabled=TRUE")),active.epoch(),active.digest(),"",runtime(),"",Instant.now().plusSeconds(1800));
                    validateShape(p);String snapshot=snapshot(c,p),digest=sha(CODEC.encode(candidate(PlatformUserCreateInitialization.registry(c),active,p)));
                    p=new Plan(p.commandId(),p.operator(),p.ticket(),p.serverUuid(),p.reviewer(),p.menu(),p.epoch(),p.baseDigest(),snapshot,p.runtimeDigest(),digest,p.expiresAt());
                    c.rollback();Files.createFile(file,java.nio.file.attribute.PosixFilePermissions.asFileAttribute(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
                    Files.write(file,PlatformUserCreateInitialization.JSON.writeValueAsBytes(p));System.out.println("Prepared; no authorization changed. SHA256="+sha(Files.readAllBytes(file)));return;
                }
                if(args.length!=2||!Files.getPosixFilePermissions(file).equals(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")))throw new IllegalArgumentException("0600 plan required");
                var bytes=Files.readAllBytes(file);var p=PlatformUserCreateInitialization.JSON.readValue(bytes,Plan.class);validateShape(p);
                if(!p.serverUuid().equals(scalar(c,"SELECT @@server_uuid"))||!"tiny_web".equals(scalar(c,"SELECT DATABASE()"))||!p.runtimeDigest().equals(runtime())||!Instant.now().isBefore(p.expiresAt()))throw new IllegalStateException("Target/runtime/lifetime drift");
                if(active.epoch()!=p.epoch()||!active.digest().equals(p.baseDigest())||!snapshot(c,p).equals(p.snapshot()))throw new IllegalStateException("Policy/identity/role baseline drift");
                var candidate=candidate(PlatformUserCreateInitialization.registry(c),active,p);byte[] document=CODEC.encode(candidate);if(!sha(document).equals(p.candidateDigest()))throw new IllegalStateException("Candidate drift");
                long role=reviewerRole(c);
                long assignment=insert(c,"INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,granted_at) VALUES('USER',?,?,NULL,'PLATFORM',NULL,'ACTIVE',NOW(),NOW())",p.reviewer(),role);
                for(var e:entries(PlatformUserCreateInitialization.registry(c),p)){
                    long permission=Long.parseLong(scalar(c,"SELECT id FROM permission WHERE tenant_id IS NULL AND enabled=TRUE AND permission_code=? FOR UPDATE",e.action()));
                    long relation=insert(c,"INSERT INTO role_permission(role_id,permission_id,tenant_id) VALUES(?,?,NULL)",role,permission);
                    PlatformUserCreateInitialization.requireLegacySourceModel(c);
                    update(c,"INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,0)",relation,new String(CODEC.encodeCondition(e.condition()),StandardCharsets.UTF_8));
                }
                update(c,"INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(?,?,?,?)",candidate.epoch(),document,sha(document),p.operator());
                update(c,"UPDATE pbac_policy_head SET epoch=? WHERE id=1 AND epoch=?",candidate.epoch(),p.epoch());
                update(c,"INSERT INTO pbac_role_reviewer_initialization(initialization_key,command_id,operator_identity,ticket,plan_sha256,server_uuid,reviewer_id,requester_id,role_id,assignment_id,plan_document,base_epoch,result_epoch,result_digest) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",KEY,p.commandId(),p.operator(),p.ticket(),sha(bytes),p.serverUuid(),p.reviewer(),null,role,assignment,new String(bytes,StandardCharsets.UTF_8),p.epoch(),candidate.epoch(),sha(document));
                PlatformUserCreateInitialization.fence(c);
                if(args[0].equals("verify-rollback")){c.rollback();open(c);if(!Long.toString(p.epoch()).equals(scalar(c,"SELECT epoch FROM pbac_policy_head WHERE id=1"))||!snapshot(c,p).equals(p.snapshot()))throw new IllegalStateException("Rollback verification failed");c.rollback();System.out.println("PASS source/assignment/policy/receipt rollback");}
                else{c.commit();System.out.println("COMMITTED reviewer="+p.reviewer()+" role="+role+" assignment="+assignment+" epoch="+candidate.epoch()+"; no approval or beneficiary binding performed");}
            }catch(Exception failure){c.rollback();throw failure;}
        }
    }
    static void validateShape(Plan p){
        PlatformUserCreateInitialization.text(p.operator(),100);PlatformUserCreateInitialization.text(p.ticket(),200);UUID.fromString(p.commandId());
        if(p.reviewer()<=0)throw new IllegalArgumentException("Explicit reviewer required");
    }
    static String snapshot(Connection c,Plan p)throws Exception {
        StringBuilder b=new StringBuilder();var users=new TreeSet<Long>();users.add(p.reviewer());
        for(long id:users)b.append(scalar(c,"SELECT CONCAT(u.id,':',u.username,':',p.status) FROM user u JOIN platform_user_profile p ON p.user_id=u.id WHERE u.id=? AND u.enabled=TRUE AND u.account_non_expired=TRUE AND u.account_non_locked=TRUE AND u.credentials_non_expired=TRUE AND p.status='ACTIVE' FOR UPDATE",id)).append('\n');
        if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM role_assignment WHERE principal_type='USER' AND principal_id=?",p.reviewer())))throw new IllegalStateException("Fresh reviewer without existing roles required");
        long role=reviewerRole(c);
        b.append(scalar(c,"SELECT CONCAT(id,':',code,':',definition_revision,':',enabled,':',builtin,':',approval_mode) FROM role WHERE id=? FOR UPDATE",role));
        if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM role_permission WHERE role_id=?",role)) || !"0".equals(scalar(c,"SELECT COUNT(*) FROM role_assignment WHERE role_id=?",role)))
            throw new IllegalStateException("Formal reviewer role already provisioned; initialization cannot replace existing sources");
        return sha(b.toString().getBytes(StandardCharsets.UTF_8));
    }
    static long reviewerRole(Connection c)throws Exception {
        return Long.parseLong(scalar(c,"SELECT id FROM role WHERE code=? AND builtin=TRUE AND enabled=TRUE AND tenant_id IS NULL AND role_level='PLATFORM' AND approval_mode='ONE_STEP' FOR UPDATE",ROLE));
    }
    static void open(Connection c)throws Exception{if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM pbac_role_reviewer_initialization WHERE initialization_key=?",KEY)))throw new IllegalStateException("Initialization permanently closed; revoked authority cannot be recreated");}
    static String runtime()throws Exception{return sha((PlatformUserCreateInitialization.runtimeDigest()+sha(Files.readAllBytes(Path.of("scripts/platform/bootstrap/PlatformRoleApprovalInitialization.java")))).getBytes(StandardCharsets.UTF_8));}
    static String sha(byte[] x)throws Exception{return PlatformUserCreateInitialization.sha(x);}
    static String scalar(Connection c,String sql,Object...a)throws Exception{return PlatformUserCreateInitialization.scalar(c,sql,a);}
    static void update(Connection c,String sql,Object...a)throws Exception{PlatformUserCreateInitialization.update(c,sql,a);}
    static long insert(Connection c,String sql,Object...a)throws Exception{return PlatformUserCreateInitialization.insert(c,sql,a);}
}
