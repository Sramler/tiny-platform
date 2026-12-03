import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Explicit local standing governance provisioning. No policy publication or authentication writes. */
public final class StandingPolicyGovernance {
 static final String KEY="STANDING_POLICY_GOVERNANCE_1481_3289_20261022";
 static final Path SOURCE=Path.of("scripts/platform/bootstrap/StandingPolicyGovernance.java");
 record Plan(String commandId,String operator,String ticket,String deploymentUid,String serverUuid,String database,
   long epoch,String policyDigest,String proposerSnapshot,String reviewerSnapshot,String runtimeDigest,Instant startsAt) {}
 static void boundary(Plan p) {
  AccountSoftDeleteGovernanceRecovery.canonicalUuid(p.commandId());
  PlatformUserCreateInitialization.text(p.operator(),100);PlatformUserCreateInitialization.text(p.ticket(),200);
  if(!p.deploymentUid().equals("LOCAL_IDEA_DEV:/Users/bliu/code/tiny-platform:tiny_web")||!p.database().equals("tiny_web")||p.epoch()!=12)throw new IllegalArgumentException("Exact local deployment and epoch required");
  if(p.startsAt()==null||p.startsAt().getNano()!=0)throw new IllegalArgumentException("Exact start required");
  for(String h:List.of(p.policyDigest(),p.proposerSnapshot(),p.reviewerSnapshot(),p.runtimeDigest()))if(!h.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Bound digests required");
 }
 public static void main(String[] a)throws Exception {
  if(a.length<2||!Set.of("prepare","verify-rollback","apply","revoke").contains(a[0]))throw new IllegalArgumentException("prepare PLAN OPERATOR TICKET DEPLOYMENT_UID | verify-rollback PLAN | apply PLAN | revoke PLAN");
  Path file=Path.of(a[1]);String password=Objects.requireNonNull(System.getenv("DB_PASSWORD"),"DB_PASSWORD");
  try(Connection c=DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/tiny_web?serverTimezone=UTC&useSSL=false",Objects.requireNonNullElse(System.getenv("DB_USER"),"root"),password)) {
   c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
   if(!"1".equals(q(c,"SELECT GET_LOCK('pbac.standing-governance',0)")))throw new IllegalStateException("Maintenance locked");c.setAutoCommit(false);
   try {
    PlatformUserCreateInitialization.fence(c);
    if(a[0].equals("prepare")) {
     if(a.length!=5||Files.exists(file)||Files.isSymbolicLink(file))throw new IllegalArgumentException("New private plan required");
     var active=PlatformUserCreateInitialization.active(c);
     Plan p=new Plan(UUID.randomUUID().toString(),a[2],a[3],a[4],q(c,"SELECT @@server_uuid"),q(c,"SELECT DATABASE()"),active.epoch(),active.digest(),AccountSoftDeleteGovernanceRecovery.subject(c,1481),AccountSoftDeleteGovernanceRecovery.subject(c,3289),runtime(),AccountSoftDeleteGovernanceRecovery.serverNow(c).truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
     boundary(p);oldClosed(c);unused(c);c.rollback();
     Files.createFile(file,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));Files.write(file,PlatformUserCreateInitialization.JSON.writeValueAsBytes(p));System.out.println("PREPARED: standing pair, no authorization committed");return;
    }
    if(a.length!=2||Files.isSymbolicLink(file)||!Files.isRegularFile(file)||Files.size(file)>65536||!Files.getPosixFilePermissions(file).equals(PosixFilePermissions.fromString("rw-------")))throw new IllegalArgumentException("Private bounded plan required");
    Plan p=PlatformUserCreateInitialization.JSON.readValue(Files.readAllBytes(file),Plan.class);boundary(p);
    if(!p.serverUuid().equals(q(c,"SELECT @@server_uuid"))||!p.database().equals(q(c,"SELECT DATABASE()"))||!p.runtimeDigest().equals(runtime()))throw new IllegalStateException("Deployment/runtime drift");
    oldClosed(c);
    if(a[0].equals("revoke")){revoke(c,p);PlatformUserCreateInitialization.fence(c);c.commit();System.out.println("REVOKED: standing sources permanently closed");return;}
    unused(c);var active=PlatformUserCreateInitialization.active(c);
    if(active.epoch()!=p.epoch()||!active.digest().equals(p.policyDigest())||!p.proposerSnapshot().equals(AccountSoftDeleteGovernanceRecovery.subject(c,1481))||!p.reviewerSnapshot().equals(AccountSoftDeleteGovernanceRecovery.subject(c,3289)))throw new IllegalStateException("Reviewed snapshot changed");
    String before=AccountSoftDeleteGovernanceRecovery.sourceFence(c);
    var bridge=new AccountSoftDeleteGovernanceRecovery.Plan(p.commandId(),p.operator(),p.ticket(),p.serverUuid(),p.database(),1481,3289,12,p.policyDigest(),p.policyDigest(),p.commandId(),p.policyDigest(),p.proposerSnapshot(),p.reviewerSnapshot(),p.runtimeDigest(),"Asia/Shanghai",p.startsAt(),p.startsAt().plusSeconds(1800),3295,p.policyDigest());
    var result=AccountSoftDeleteGovernanceRecovery.provision(c,bridge);
    AccountSoftDeleteGovernanceRecovery.validateNewSources(c,bridge,result);
    var entries=PlatformUserCreateInitialization.JSON.valueToTree(result).path("entries");
    for(var e:entries){u(c,"UPDATE role_assignment SET end_time=NULL WHERE id=? AND role_id=?",e.path("assignmentId").asLong(),e.path("roleId").asLong());u(c,"UPDATE role SET code=?,name=?,description=? WHERE id=?","policy-standing-"+p.commandId().substring(0,8)+"-"+e.path("governanceRole").asText().toLowerCase(Locale.ROOT),e.path("governanceRole").asText().equals("PROPOSER")?"正式策略治理提案人":"正式策略治理审批人","Standing governance; revoke with dedicated lifecycle command",e.path("roleId").asLong());}
    Map<String,Object> standing=new LinkedHashMap<>(result);standing.put("sourceKind","STANDING_HUMAN_POLICY_GOVERNANCE");standing.put("workload",KEY);standing.put("expiresAt",null);
    String json=PlatformUserCreateInitialization.JSON.writeValueAsString(standing),hash=AccountSoftDeleteGovernanceRecovery.sha(Files.readAllBytes(file));
    u(c,"INSERT INTO pbac_human_policy_governance_receipt(command_id,intent_sha256,snapshot_sha256,plan_sha256,operator_identity,target_document,result_document,created_at) VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP(6))",p.commandId(),hash,AccountSoftDeleteGovernanceRecovery.sha((p.proposerSnapshot()+p.reviewerSnapshot()).getBytes(StandardCharsets.UTF_8)),hash,p.operator(),PlatformUserCreateInitialization.JSON.writeValueAsString(Map.of("workload",KEY,"deploymentUid",p.deploymentUid(),"serverUuid",p.serverUuid(),"database",p.database(),"standing",true)),json);
    verify(c,p,json);audit(c,p,"STANDING_POLICY_GOVERNANCE_PROVISION",json);PlatformUserCreateInitialization.fence(c);
    if(a[0].equals("verify-rollback")){revoke(c,p);revoke(c,p);c.rollback();unused(c);if(!before.equals(AccountSoftDeleteGovernanceRecovery.sourceFence(c)))throw new IllegalStateException("Rollback drift");c.rollback();System.out.println("PASS: standing sources/navigation/conditions/audit/receipt atomic rollback");}
    else {c.commit();System.out.println("APPLIED: new standing sources only, policy unchanged; command="+p.commandId());}
   }catch(Exception e){c.rollback();throw e;}
  }
 }
 static void verify(Connection c,Plan p,String json)throws Exception {
  var es=PlatformUserCreateInitialization.JSON.readTree(json).path("entries");if(es.size()!=2)throw new IllegalStateException("Exact pair required");
  for(var e:es){long role=e.path("roleId").asLong(),id=e.path("assignmentId").asLong(),actor=e.path("subjectId").asLong();
   if(actor!=(e.path("governanceRole").asText().equals("PROPOSER")?1481:3289)||!"1".equals(q(c,"SELECT COUNT(*) FROM role_assignment a JOIN role r ON r.id=a.role_id WHERE a.id=? AND a.role_id=? AND a.principal_id=? AND a.status='ACTIVE' AND a.end_time IS NULL AND r.enabled=TRUE",id,role,actor)))throw new IllegalStateException("Standing source drift");
   if(!"1".equals(q(c,"SELECT COUNT(*) FROM role_assignment WHERE role_id=?",role)))throw new IllegalStateException("Extra assignment");
   if(!"2".equals(q(c,"SELECT COUNT(*) FROM role_permission WHERE role_id=?",role))||!"2".equals(q(c,"SELECT COUNT(*) FROM role_navigation_grant WHERE role_id=?",role)))throw new IllegalStateException("Exact grants and navigation required");
   for(var g:e.path("grants")){long edge=g.path("relationId").asLong();if(!"1".equals(q(c,"SELECT COUNT(*) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE rp.id=? AND rp.role_id=? AND p.id=? AND p.permission_code=? AND p.enabled=TRUE",edge,role,g.path("permissionId").asLong(),g.path("action").asText())))throw new IllegalStateException("Grant drift");String condition=q(c,"SELECT condition_document FROM pbac_grant_condition WHERE role_permission_id=?",edge);if(!AccountSoftDeleteGovernanceRecovery.condition(actor).equals(PlatformUserCreateInitialization.CODEC.decodeCondition(condition.getBytes(StandardCharsets.UTF_8))))throw new IllegalStateException("Condition drift");}
   for(long menu:AccountSoftDeleteGovernanceRecovery.navigationMenus(c))if(!"1".equals(q(c,"SELECT COUNT(*) FROM role_navigation_grant WHERE role_id=? AND carrier_type='MENU' AND carrier_id=?",role,menu)))throw new IllegalStateException("Navigation drift");
  }
 }
 static void revoke(Connection c,Plan p)throws Exception {
  String json=q(c,"SELECT CAST(result_document AS CHAR) FROM pbac_human_policy_governance_receipt WHERE command_id=? FOR UPDATE",p.commandId());
  boolean changed=false;
  for(var e:PlatformUserCreateInitialization.JSON.readTree(json).path("entries")){
   long role=e.path("roleId").asLong(),id=e.path("assignmentId").asLong();String cmd=UUID.nameUUIDFromBytes((p.commandId()+":standing-revoke:"+role).getBytes(StandardCharsets.UTF_8)).toString();
   if(!"0".equals(q(c,"SELECT COUNT(*) FROM pbac_human_policy_governance_lifecycle_receipt WHERE command_id=?",cmd))){if(!"1".equals(q(c,"SELECT COUNT(*) FROM role r JOIN role_assignment a ON a.role_id=r.id WHERE r.id=? AND a.id=? AND r.enabled=FALSE AND a.status='REVOKED'",role,id)))throw new IllegalStateException("Replay drift");continue;}
   changed=true;verify(c,p,json);String code=q(c,"SELECT code FROM role WHERE id=? FOR UPDATE",role);
   // Revoke both sources before receipts are checked on the next invocation.
   u(c,"INSERT INTO pbac_human_policy_governance_lifecycle_receipt(command_id,provision_command_id,role_id,assignment_id,role_code,operation,intent_sha256,source_before_sha256,operator_identity,result_document,created_at) VALUES(?,?,?,?,?,'REVOKE',?,?,?,?,UTC_TIMESTAMP(6))",cmd,p.commandId(),role,id,code,p.runtimeDigest(),AccountSoftDeleteGovernanceRecovery.sha(json.getBytes(StandardCharsets.UTF_8)),p.operator(),json);
  }
  if(!changed)return;
  for(var e:PlatformUserCreateInitialization.JSON.readTree(json).path("entries")){u(c,"UPDATE role_assignment SET status='REVOKED' WHERE id=?",e.path("assignmentId").asLong());u(c,"UPDATE role SET enabled=FALSE WHERE id=?",e.path("roleId").asLong());}audit(c,p,"STANDING_POLICY_GOVERNANCE_REVOKE",json);
 }
 static void oldClosed(Connection c)throws Exception {
  for(long role:new long[]{4170,4171,4177,4178})if(!"1".equals(q(c,"SELECT COUNT(*) FROM role r JOIN role_assignment a ON a.role_id=r.id WHERE r.id=? AND r.enabled=FALSE AND a.status='REVOKED'",role))||!"1".equals(q(c,"SELECT COUNT(*) FROM pbac_human_policy_governance_lifecycle_receipt WHERE role_id=? AND operation='REVOKE'",role)))throw new IllegalStateException("Old sources must remain permanently closed");
 }
 static void unused(Connection c)throws Exception{if(!"0".equals(q(c,"SELECT COUNT(*) FROM pbac_human_policy_governance_receipt WHERE JSON_UNQUOTE(JSON_EXTRACT(target_document,'$.workload'))=?",KEY)))throw new IllegalStateException("Standing initialization permanently consumed");}
 static void audit(Connection c,Plan p,String event,String json)throws Exception{u(c,"INSERT INTO authorization_audit_log(event_type,actor_user_id,scope_type,module,resource_permission,event_detail,result) VALUES(?,NULL,'PLATFORM','offline-policy-governance',?,?,'SUCCESS')",event,KEY,PlatformUserCreateInitialization.JSON.writeValueAsString(Map.of("operator",p.operator(),"ticket",p.ticket(),"deploymentUid",p.deploymentUid(),"result",json)));}
 static String runtime()throws Exception{return AccountSoftDeleteGovernanceRecovery.sha((AccountSoftDeleteGovernanceRecovery.runtimeDigest()+AccountSoftDeleteGovernanceRecovery.sha(Files.readAllBytes(SOURCE))).getBytes(StandardCharsets.UTF_8));}
 static String q(Connection c,String s,Object...a)throws Exception{return AccountSoftDeleteGovernanceRecovery.scalar(c,s,a);}
 static void u(Connection c,String s,Object...a)throws Exception{AccountSoftDeleteGovernanceRecovery.update(c,s,a);}
}
