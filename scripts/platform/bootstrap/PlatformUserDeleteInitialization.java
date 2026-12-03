import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Explicit offline one-action install after a normally approved generic policy release.
 * Never publishes policy, changes authentication, recovers deleted sources, or adds missing ancestors. */
public final class PlatformUserDeleteInitialization {
    static final String KEY="PLATFORM_USER_DELETE", ACTION="platform:user:delete", ZONE="Asia/Shanghai";
    static final Path SOURCE=Path.of("scripts/platform/bootstrap/PlatformUserDeleteInitialization.java");
    static final Path DDL=Path.of("tiny-platform-boot/src/main/resources/db/changelog/456-platform-user-delete-initialization.yaml");
    static final Path MASTER=Path.of("tiny-platform-boot/src/main/resources/db/changelog/db.changelog-master.yaml");
    public record Plan(String commandId,String operator,String ticket,String database,String serverUuid,long subject,long role,long permission,long uiAction,
        long epoch,String policyDigest,String identitySnapshot,String holdersSnapshot,String resourceSnapshot,long navigationRevision,long menuVersion,String runtimeDigest,String storedTimeZone,Instant expiresAt) {}
    record Graph(String digest,long navigationRevision,long menuVersion) {}
    public static void main(String[] args)throws Exception {
        if(args.length<2||!Set.of("prepare","verify-rollback","apply").contains(args[0]))throw new IllegalArgumentException("prepare PLAN 1481 1040 21913 5804 OPERATOR TICKET | verify-rollback PLAN | apply PLAN");
        String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");Path file=Path.of(args[1]);
        try(Connection c=DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/tiny_web?serverTimezone=UTC&useSSL=false",Objects.requireNonNullElse(System.getenv("DB_USER"),"root"),password)){
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);if(!"1".equals(scalar(c,"SELECT GET_LOCK('pbac.platform-delete.initialization',0)")))throw new IllegalStateException("Initialization already running");c.setAutoCommit(false);
            try {
                PlatformUserCreateInitialization.fence(c);requireOpen(c);
                if(args[0].equals("prepare")){
                    if(args.length!=8||Files.exists(file)||Files.isSymbolicLink(file))throw new IllegalArgumentException("Explicit new plan required");
                    long subject=Long.parseLong(args[2]),role=Long.parseLong(args[3]),permission=Long.parseLong(args[4]),ui=Long.parseLong(args[5]);
                    approvedTargets(subject,role,permission,ui);PlatformUserCreateInitialization.text(args[6],100);PlatformUserCreateInitialization.text(args[7],200);
                    var policy=PlatformUserCreateInitialization.active(c);validatePolicy(policy.release());
                    var graph=graph(c,role,permission,ui);
                    var plan=new Plan(UUID.randomUUID().toString(),args[6],args[7],scalar(c,"SELECT DATABASE()"),scalar(c,"SELECT @@server_uuid"),subject,role,permission,ui,policy.epoch(),policy.digest(),identity(c,subject,role),holders(c,role),graph.digest(),graph.navigationRevision(),graph.menuVersion(),runtimeDigest(),ZONE,PolicyGovernanceRecovery.serverNow(c).plusSeconds(1800));
                    c.rollback();Files.createFile(file,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));Files.write(file,PlatformUserCreateInitialization.JSON.writeValueAsBytes(plan));System.out.println("PREPARED: explicit single-action source/nav, no writes; planSha256="+sha(Files.readAllBytes(file)));return;
                }
                if(args.length!=2||Files.isSymbolicLink(file)||!Files.isRegularFile(file)||Files.size(file)>65536||!Files.getPosixFilePermissions(file).equals(PosixFilePermissions.fromString("rw-------")))throw new IllegalArgumentException("Bounded 0600 private plan required");
                byte[] bytes=Files.readAllBytes(file);var p=PlatformUserCreateInitialization.JSON.readValue(bytes,Plan.class);validate(c,p);
                var policy=PlatformUserCreateInitialization.active(c);validatePolicy(policy.release());if(policy.epoch()!=p.epoch()||!policy.digest().equals(p.policyDigest()))throw new IllegalStateException("Reviewed policy head drift");
                var graph=graph(c,p.role(),p.permission(),p.uiAction());if(!graph.digest().equals(p.resourceSnapshot())||graph.navigationRevision()!=p.navigationRevision()||graph.menuVersion()!=p.menuVersion()||!identity(c,p.subject(),p.role()).equals(p.identitySnapshot())||!holders(c,p.role()).equals(p.holdersSnapshot()))throw new IllegalStateException("Identity, source, resource, navigation or menu drift");
                String before=rollbackFence(c,p);long edge=PlatformUserCreateInitialization.insert(c,"INSERT INTO role_permission(tenant_id,role_id,permission_id) VALUES(NULL,?,?)",p.role(),p.permission());
                PlatformUserCreateInitialization.requireLegacySourceModel(c);
                update(c,"INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,0)",edge,new String(PlatformUserCreateInitialization.CODEC.encodeCondition(condition(p.subject())),StandardCharsets.UTF_8));
                update(c,"INSERT INTO role_navigation_grant(role_id,carrier_type,carrier_id,created_at,created_by) VALUES(?,'UI_ACTION',?,CURRENT_TIMESTAMP(6),?)",p.role(),p.uiAction(),p.subject());
                long navigation=Math.addExact(p.navigationRevision(),1),menu=Math.addExact(p.menuVersion(),1);
                if("0".equals(scalar(c,"SELECT COUNT(*) FROM role_navigation_revision WHERE role_id=?",p.role())))update(c,"INSERT INTO role_navigation_revision(role_id,revision) VALUES(?,?)",p.role(),navigation);
                else update(c,"UPDATE role_navigation_revision SET revision=? WHERE role_id=? AND revision=?",navigation,p.role(),p.navigationRevision());
                update(c,"UPDATE runtime_version_signal SET version_seq=?,version_value=CAST(? AS CHAR),reason='platform-user-delete-initialization',updated_at=NOW() WHERE version_domain='MENU_CONFIG' AND tenant_id IS NULL AND scope_type='PLATFORM' AND scope_id IS NULL AND version_seq=?",menu,menu,p.menuVersion());
                validateInstalled(c,p,edge,navigation,menu);
                update(c,"INSERT INTO pbac_platform_delete_initialization(initialization_key,command_id,operator_identity,ticket,plan_sha256,server_uuid,subject_id,role_id,permission_id,ui_action_id,role_permission_id,policy_epoch,policy_digest,result_navigation_revision,result_menu_version) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",KEY,p.commandId(),p.operator(),p.ticket(),sha(bytes),p.serverUuid(),p.subject(),p.role(),p.permission(),p.uiAction(),edge,p.epoch(),p.policyDigest(),navigation,menu);
                var detail=Map.of("commandId",p.commandId(),"planSha256",sha(bytes),"subjectId",p.subject(),"roleId",p.role(),"permissionId",p.permission(),"uiActionId",p.uiAction(),"relationId",edge,"runtimeActorFabricated",false,"policyPublished",false);
                update(c,"INSERT INTO authorization_audit_log(event_type,actor_user_id,scope_type,module,resource_permission,event_detail,result) VALUES('PBAC_PLATFORM_DELETE_INITIALIZATION',NULL,'PLATFORM','offline-platform-delete',?,?, 'SUCCESS')",ACTION,PlatformUserCreateInitialization.JSON.writeValueAsString(detail));
                validateInstalled(c,p,edge,navigation,menu);validate(c,p);PlatformUserCreateInitialization.fence(c);
                if(args[0].equals("verify-rollback")){c.rollback();requireOpen(c);if(!rollbackFence(c,p).equals(before))throw new IllegalStateException("Initialization rollback mismatch");c.rollback();System.out.println("PASS: source/condition/nav/revisions/MENU_CONFIG/audit/receipt rolled back atomically");}
                else {c.commit();System.out.println("COMMITTED: one explicit platform:user:delete source and nav; policy unchanged");}
            }catch(Exception failure){c.rollback();throw failure;}
        }
    }
    static void approvedTargets(long subject,long role,long permission,long ui){if(subject!=1481||role!=1040||permission!=21913||ui!=5804)throw new IllegalArgumentException("Exact explicitly approved installation targets required");}
    static Condition condition(long subject){if(subject!=1481)throw new IllegalArgumentException("Explicit installation operator required");return new Constant(true);}
    static void validatePolicy(PolicyRelease release){
        if(release.epoch()!=10)throw new IllegalStateException("Normally published epoch10 required");
        var policies=release.policies().stream().filter(p->p.action().equals(ACTION)).toList();
        var recency=new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("RECENT"));
        if(policies.size()!=1||!policies.getFirst().scope().equals(new Scope(ScopeKind.PLATFORM,"platform"))||!policies.getFirst().resourceType().equals("platform-user")||policies.getFirst().effect()!=Effect.ALLOW||!policies.getFirst().condition().equals(recency)||!policies.getFirst().obligations().isEmpty())throw new IllegalStateException("Generic published delete policy required");
    }
    static String identity(Connection c,long subject,long role)throws Exception {
        String global=PolicyGovernanceRecovery.subject(c,subject);
        LocalDateTime now=PolicyGovernanceRecovery.storedCivil(PolicyGovernanceRecovery.serverNow(c));
        String assignment=scalar(c,"SELECT CONCAT(a.id,':',a.start_time,':',COALESCE(a.end_time,''),':',r.code) FROM role_assignment a JOIN role r ON r.id=a.role_id WHERE a.principal_id=? AND a.role_id=? AND a.principal_type='USER' AND a.tenant_id IS NULL AND a.scope_type='PLATFORM' AND a.scope_id IS NULL AND a.status='ACTIVE' AND a.start_time<=? AND (a.end_time IS NULL OR a.end_time>?) AND r.tenant_id IS NULL AND r.role_level='PLATFORM' AND r.enabled=TRUE AND r.code='ROLE_SUPER_ADMIN' FOR UPDATE",subject,role,now,now);
        long assignmentId=Long.parseLong(assignment.split(":",2)[0]);
        String roleGeneration=scalar(c,"SELECT generation FROM pbac_authorization_source_revision WHERE source_kind='ROLE' AND source_id=? FOR SHARE",role);
        String assignmentGeneration=scalar(c,"SELECT generation FROM pbac_authorization_source_revision WHERE source_kind='ASSIGNMENT' AND source_id=? FOR SHARE",assignmentId);
        return sha((global+"|"+assignment+"|"+roleGeneration+"|"+assignmentGeneration).getBytes(StandardCharsets.UTF_8));
    }
    static String holders(Connection c,long role)throws Exception {
        LocalDateTime now=PolicyGovernanceRecovery.storedCivil(PolicyGovernanceRecovery.serverNow(c));
        var assignments=rows(c,"SELECT JSON_OBJECT('assignmentId',a.id,'subjectId',a.principal_id,'start',a.start_time,'end',a.end_time,'status',a.status,'enabled',CAST(u.enabled AS SIGNED),'platformStatus',p.status) FROM role_assignment a JOIN `user` u ON u.id=a.principal_id LEFT JOIN platform_user_profile p ON p.user_id=u.id WHERE a.role_id=? AND a.principal_type='USER' AND a.tenant_id IS NULL AND a.scope_type='PLATFORM' AND a.scope_id IS NULL AND a.status='ACTIVE' AND (a.end_time IS NULL OR a.end_time>?) ORDER BY a.principal_id,a.id FOR UPDATE",role,now);
        if(assignments.isEmpty())throw new IllegalStateException("Explicit current role holders required");
        return sha(assignments.toString().getBytes(StandardCharsets.UTF_8));
    }
    static List<String> rows(Connection c,String sql,Object...args)throws Exception {var result=new ArrayList<String>();try(var statement=PlatformUserCreateInitialization.statement(c,sql,args);var rs=statement.executeQuery()){while(rs.next()){if(result.size()>=10000)throw new IllegalStateException("Installation snapshot budget exceeded");result.add(rs.getString(1));}}return List.copyOf(result);}
    static Graph graph(Connection c,long role,long permission,long target)throws Exception {
        if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM role_permission WHERE role_id=? AND permission_id=? FOR UPDATE",role,permission)))throw new IllegalStateException("Existing source must use ordinary governed commands");
        if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM role_navigation_grant WHERE role_id=? AND carrier_type='UI_ACTION' AND carrier_id=?",role,target)))throw new IllegalStateException("Target navigation already selected");
        String definition=scalar(c,"SELECT CONCAT(p.id,':',p.permission_code,':',v.generation) FROM permission p JOIN pbac_authorization_source_revision v ON v.source_kind='PERMISSION' AND v.source_id=p.id WHERE p.id=? AND p.tenant_id IS NULL AND p.enabled=TRUE AND BINARY p.permission_code=BINARY ? FOR UPDATE",permission,ACTION);
        if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM ui_action u WHERE u.id=? AND u.tenant_id IS NULL AND BINARY u.resource_level=BINARY 'PLATFORM' AND u.page_path='/platform/users' AND u.action_key='batch-delete' AND u.presentation_kind='UI_ACTION' AND u.enabled=1 AND u.dependency_declared=1",target)))throw new IllegalStateException("Exact enabled delete UI resource required");
        if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM ui_action_permission_requirement WHERE ui_action_id=?",target))||!"1".equals(scalar(c,"SELECT COUNT(*) FROM ui_action_permission_requirement WHERE ui_action_id=? AND tenant_id IS NULL AND requirement_group=0 AND permission_id=? AND negated=FALSE",target,permission)))throw new IllegalStateException("Exact delete UI business requirement required");
        if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM ui_action_api_dependency WHERE ui_action_id=?",target))||!"1".equals(scalar(c,"SELECT COUNT(*) FROM ui_action_api_dependency d JOIN api_endpoint a ON a.id=d.api_endpoint_id WHERE d.ui_action_id=? AND a.tenant_id IS NULL AND BINARY a.resource_level=BINARY 'PLATFORM' AND a.enabled=TRUE AND a.uri='/platform/users/batch-delete' AND a.method='POST' AND (SELECT COUNT(*) FROM api_endpoint_permission_requirement r WHERE r.api_endpoint_id=a.id)=1 AND EXISTS(SELECT 1 FROM api_endpoint_permission_requirement r WHERE r.api_endpoint_id=a.id AND r.tenant_id IS NULL AND r.requirement_group=0 AND r.permission_id=? AND r.negated=FALSE)",target,permission)))throw new IllegalStateException("Exact enabled delete API dependency required");
        var parents=new ArrayList<String>();var visited=new HashSet<Long>();Long ui=target;Long menu=null;
        while(ui!=null){if(!visited.add(ui)||visited.size()>64)throw new IllegalStateException("UI ancestry cycle or budget exceeded");
            String raw=scalar(c,"SELECT JSON_OBJECT('id',id,'menu',parent_menu_id,'parent',parent_ui_action_id,'path',page_path,'level',resource_level,'owner',tenant_id,'enabled',CAST(enabled AS SIGNED)) FROM ui_action WHERE id=? FOR UPDATE",ui);var node=PlatformUserCreateInitialization.JSON.readTree(raw);
            if(!node.path("owner").isNull()||!node.path("level").asText().equals("PLATFORM")||!node.path("path").asText().equals("/platform/users")||node.path("enabled").asInt()!=1||node.path("menu").isNull())throw new IllegalStateException("Cross-scope or disabled UI ancestor");
            long currentMenu=node.path("menu").asLong();if(menu!=null&&menu!=currentMenu)throw new IllegalStateException("Cross-page UI ancestor");menu=currentMenu;
            if(ui!=target)selected(c,role,"UI_ACTION",ui);parents.add(raw);ui=node.path("parent").isNull()?null:node.path("parent").asLong();
        }
        boolean page=true;visited.clear();while(menu!=null&&menu!=0){if(!visited.add(menu)||visited.size()>64)throw new IllegalStateException("Menu ancestry cycle or budget exceeded");
            String raw=scalar(c,"SELECT JSON_OBJECT('id',id,'parent',parent_id,'level',resource_level,'owner',tenant_id,'enabled',CAST(enabled AS SIGNED),'hidden',CAST(hidden AS SIGNED),'path',path,'type',type) FROM menu WHERE id=? FOR UPDATE",menu);var node=PlatformUserCreateInitialization.JSON.readTree(raw);
            if(!node.path("owner").isNull()||!node.path("level").asText().equals("PLATFORM")||node.path("enabled").asInt()!=1||node.path("hidden").asInt()!=0)throw new IllegalStateException("Cross-scope, disabled or hidden menu ancestor");
            if(page ? (node.path("type").asInt()!=1||!node.path("path").asText().equals("/platform/users")) : node.path("type").asInt()!=0)throw new IllegalStateException("Page/menu ancestry type or route mismatch");page=false;
            selected(c,role,"MENU",menu);parents.add(raw);menu=node.path("parent").isNull()?null:node.path("parent").asLong();
        }
        long revision=Long.parseLong(scalar(c,"SELECT COALESCE((SELECT revision FROM role_navigation_revision WHERE role_id=? FOR UPDATE),0)",role));
        String signal=scalar(c,"SELECT JSON_OBJECT('seq',version_seq,'value',version_value,'reason',reason) FROM runtime_version_signal WHERE version_domain='MENU_CONFIG' AND tenant_id IS NULL AND scope_type='PLATFORM' AND scope_id IS NULL FOR UPDATE");
        long menuVersion=PlatformUserCreateInitialization.JSON.readTree(signal).path("seq").asLong();if(menuVersion<=0)throw new IllegalStateException("Current MENU_CONFIG signal required");
        String all=rows(c,"SELECT CONCAT(carrier_type,':',carrier_id) FROM role_navigation_grant WHERE role_id=? ORDER BY carrier_type,carrier_id FOR UPDATE",role).toString();
        return new Graph(sha((definition+"|"+parents+"|"+all+"|"+revision+"|"+signal).getBytes(StandardCharsets.UTF_8)),revision,menuVersion);
    }
    static void selected(Connection c,long role,String kind,long id)throws Exception {if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM role_navigation_grant WHERE role_id=? AND carrier_type=? AND carrier_id=?",role,kind,id)))throw new IllegalStateException("Required parent must already be explicitly selected: "+kind+":"+id);}
    static void validateInstalled(Connection c,Plan p,long edge,long navigation,long menu)throws Exception {
        if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM role_permission WHERE id=? AND role_id=? AND permission_id=? AND tenant_id IS NULL",edge,p.role(),p.permission())))throw new IllegalStateException("Installed source mismatch");
        PolicyGovernanceRecovery.generation(c,"ROLE_PERMISSION",edge,1);PolicyGovernanceRecovery.generation(c,"CONDITION",edge,1);
        String doc=scalar(c,"SELECT condition_document FROM pbac_grant_condition WHERE role_permission_id=? AND revision=0",edge);if(!condition(p.subject()).equals(PlatformUserCreateInitialization.CODEC.decodeCondition(doc.getBytes(StandardCharsets.UTF_8))))throw new IllegalStateException("Installed subject condition mismatch");
        selected(c,p.role(),"UI_ACTION",p.uiAction());if(!Long.toString(navigation).equals(scalar(c,"SELECT revision FROM role_navigation_revision WHERE role_id=?",p.role()))||!Long.toString(menu).equals(scalar(c,"SELECT version_seq FROM runtime_version_signal WHERE version_domain='MENU_CONFIG' AND tenant_id IS NULL AND scope_type='PLATFORM' AND scope_id IS NULL")))throw new IllegalStateException("Installed navigation signal mismatch");
        if(!Long.toString(p.epoch()).equals(scalar(c,"SELECT epoch FROM pbac_policy_head WHERE id=1")))throw new IllegalStateException("Policy changed during initialization");
    }
    static void validate(Connection c,Plan p)throws Exception {
        validatePlan(p,PolicyGovernanceRecovery.serverNow(c));
        if(!p.database().equals(scalar(c,"SELECT DATABASE()"))||!p.serverUuid().equals(scalar(c,"SELECT @@server_uuid"))||!p.runtimeDigest().equals(runtimeDigest()))throw new IllegalStateException("Reviewed database or runtime changed");
    }
    static void validatePlan(Plan p,Instant now){approvedTargets(p.subject(),p.role(),p.permission(),p.uiAction());PolicyGovernanceRecovery.canonicalUuid(p.commandId());PlatformUserCreateInitialization.text(p.operator(),100);PlatformUserCreateInitialization.text(p.ticket(),200);
        if(!"tiny_web".equals(p.database())||!ZONE.equals(p.storedTimeZone())||p.epoch()!=10||p.navigationRevision()<0||p.menuVersion()<=0||p.expiresAt()==null||!now.isBefore(p.expiresAt())||p.expiresAt().isAfter(now.plusSeconds(1800)))throw new IllegalArgumentException("Exact current bounded installation plan required");
        for(String digest:List.of(p.policyDigest(),p.identitySnapshot(),p.holdersSnapshot(),p.resourceSnapshot(),p.runtimeDigest()))if(!digest.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Complete reviewed digests required");
    }
    static void requireOpen(Connection c)throws Exception {if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM pbac_platform_delete_initialization WHERE initialization_key=? FOR UPDATE",KEY)))throw new IllegalStateException("Single-action installation permanently consumed; ordinary governance required");}
    static String rollbackFence(Connection c,Plan p)throws Exception {return scalar(c,"SELECT CONCAT((SELECT COUNT(*) FROM role_permission),':',(SELECT COUNT(*) FROM pbac_grant_condition),':',(SELECT COUNT(*) FROM role_navigation_grant),':',(SELECT COUNT(*) FROM authorization_audit_log),':',(SELECT COUNT(*) FROM pbac_platform_delete_initialization),':',COALESCE((SELECT revision FROM role_navigation_revision WHERE role_id=?),0),':',(SELECT version_seq FROM runtime_version_signal WHERE version_domain='MENU_CONFIG' AND tenant_id IS NULL AND scope_type='PLATFORM' AND scope_id IS NULL),':',(SELECT epoch FROM pbac_policy_head WHERE id=1))",p.role());}
    static String runtimeDigest()throws Exception {MessageDigest d=MessageDigest.getInstance("SHA-256");d.update(PolicyGovernanceRecovery.runtimeDigest().getBytes(StandardCharsets.UTF_8));for(Path file:List.of(SOURCE,DDL,MASTER)){d.update(file.toAbsolutePath().toString().getBytes(StandardCharsets.UTF_8));d.update(Files.readAllBytes(file));}return HexFormat.of().formatHex(d.digest());}
    static String sha(byte[] bytes)throws Exception{return PlatformUserCreateInitialization.sha(bytes);}
    static String scalar(Connection c,String sql,Object...args)throws Exception{return PlatformUserCreateInitialization.scalar(c,sql,args);}
    static void update(Connection c,String sql,Object...args)throws Exception{PlatformUserCreateInitialization.update(c,sql,args);}
}
