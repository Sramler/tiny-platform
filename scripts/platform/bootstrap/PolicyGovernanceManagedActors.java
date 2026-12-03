import com.tiny.platform.accesscontrol.application.pbac.PolicyPublication;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Offline dev governance actor handoff and separately approved finite publication workload. No runtime policy bypass,
 * authentication factors, old assignment extension, default enrollment or HTTP endpoint. */
public final class PolicyGovernanceManagedActors {
    static final String KEY="PLATFORM_USER_DELETE_9_10_MANAGED_ACTORS";
    static final String STORED_TIME_ZONE="Asia/Shanghai";
    static final Path SOURCE=Path.of("scripts/platform/bootstrap/PolicyGovernanceManagedActors.java");
    public record Plan(String commandId,String operator,String ticket,String serverUuid,String database,
        long proposer,long reviewer,long baseEpoch,String baseDigest,String handoffDigest,String candidateDigest,String handoffFile,String candidateFile,
        String originalProvisionCommandId,String originalReceiptDigest,String proposerSnapshot,String reviewerSnapshot,
        String runtimeDigest,String storedTimeZone,Instant startsAt,Instant endsAt) {}
    public static void main(String[] args)throws Exception {
        if(args.length<2 || !Set.of("prepare","verify-rollback","apply","revoke").contains(args[0]))throw new IllegalArgumentException("prepare PLAN PROPOSER REVIEWER HANDOFF CANDIDATE START END OPERATOR TICKET PREVIOUS_RECOVERY_COMMAND | verify-rollback PLAN | apply PLAN | revoke PLAN");
        Path file=Path.of(args[1]);String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
        try(Connection c=DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/tiny_web?serverTimezone=UTC&useSSL=false",Objects.requireNonNullElse(System.getenv("DB_USER"),"root"),password)){
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            if(!"1".equals(scalar(c,"SELECT GET_LOCK('pbac.policy-governance.recovery',0)")))throw new IllegalStateException("Recovery already running");
            c.setAutoCommit(false);
            try {
                PlatformUserCreateInitialization.fence(c);
                if(args[0].equals("prepare")) {
                    if(args.length!=11||Files.exists(file)||Files.isSymbolicLink(file))throw new IllegalArgumentException("Explicit new private managed-actor plan and complete reviewed inputs required");
                    long proposer=Long.parseLong(args[2]),reviewer=Long.parseLong(args[3]);
                    var active=PlatformUserCreateInitialization.active(c);if(active.epoch()!=8)throw new IllegalStateException("Exact current epoch 8 required");
                    Path handoffFile=Path.of(args[4]).toAbsolutePath(),candidateFile=Path.of(args[5]).toAbsolutePath();
                    var handoff=readPolicy(PlatformUserCreateInitialization.registry(c),handoffFile);var candidate=readPolicy(PlatformUserCreateInitialization.registry(c),candidateFile);
                    validatePolicies(PlatformUserCreateInitialization.registry(c),active.release(),handoff,candidate);
                    String original=canonicalUuid(args[10]);String originalDigest=closedRecoveryReceipt(c,original);
                    Plan p=new Plan(UUID.randomUUID().toString(),args[8],args[9],scalar(c,"SELECT @@server_uuid"),scalar(c,"SELECT DATABASE()"),proposer,reviewer,8,active.digest(),sha(PlatformUserCreateInitialization.CODEC.encode(handoff)),sha(PlatformUserCreateInitialization.CODEC.encode(candidate)),handoffFile.toString(),candidateFile.toString(),original,originalDigest,subject(c,proposer),subject(c,reviewer),runtimeDigest(),STORED_TIME_ZONE,Instant.parse(args[6]),Instant.parse(args[7]));
                    validatePlan(p,serverNow(c),true);requireOpen(c);c.rollback();
                    Files.createFile(file,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));Files.write(file,PlatformUserCreateInitialization.JSON.writeValueAsBytes(p));System.out.println("PREPARED: explicit finite candidate-bound workload; no writes. planSha256="+sha(Files.readAllBytes(file)));return;
                }
                if(args.length!=2||Files.isSymbolicLink(file)||!Files.isRegularFile(file)||Files.size(file)>65536||!Files.getPosixFilePermissions(file).equals(PosixFilePermissions.fromString("rw-------")))throw new IllegalArgumentException("Bounded private 0600 plan required");
                byte[] bytes=Files.readAllBytes(file);Plan p=PlatformUserCreateInitialization.JSON.readValue(bytes,Plan.class);
                validateTarget(c,p);validatePlan(p,serverNow(c),!args[0].equals("revoke"));
                if(args[0].equals("revoke")){revoke(c,p,sha(bytes));PlatformUserCreateInitialization.fence(c);c.commit();System.out.println("REVOKED: dedicated finite sources permanently closed; original sources unchanged");return;}
                requireOpen(c);var active=PlatformUserCreateInitialization.active(c);
                if(active.epoch()!=p.baseEpoch()||!active.digest().equals(p.baseDigest()))throw new IllegalStateException("Policy head drift");
                if(!subject(c,p.proposer()).equals(p.proposerSnapshot())||!subject(c,p.reviewer()).equals(p.reviewerSnapshot())||!closedRecoveryReceipt(c,p.originalProvisionCommandId()).equals(p.originalReceiptDigest()))throw new IllegalStateException("Reviewed original identity or receipt drift");
                var handoff=readPolicy(PlatformUserCreateInitialization.registry(c),Path.of(p.handoffFile()));var candidate=readPolicy(PlatformUserCreateInitialization.registry(c),Path.of(p.candidateFile()));
                validatePolicies(PlatformUserCreateInitialization.registry(c),active.release(),handoff,candidate);
                if(!sha(PlatformUserCreateInitialization.CODEC.encode(handoff)).equals(p.handoffDigest())||!sha(PlatformUserCreateInitialization.CODEC.encode(candidate)).equals(p.candidateDigest()))throw new IllegalStateException("Reviewed handoff or candidate digest drift");
                String before=sourceFence(c);Map<String,Object> result=PolicyGovernanceRecovery.provision(c,shared(p));
                PolicyGovernanceRecovery.validateNewSources(c,shared(p),result);
                byte[] handoffBytes=PlatformUserCreateInitialization.CODEC.encode(handoff);
                update(c,"INSERT INTO pbac_policy_release(epoch,document,digest,actor_id) VALUES(?,?,?,?)",handoff.epoch(),handoffBytes,p.handoffDigest(),p.operator());
                update(c,"UPDATE pbac_policy_head SET epoch=? WHERE id=1 AND epoch=?",handoff.epoch(),p.baseEpoch());
                String resultJson=PlatformUserCreateInitialization.JSON.writeValueAsString(result);
                String planHash=sha(bytes);
                update(c,"INSERT INTO pbac_human_policy_governance_receipt(command_id,intent_sha256,snapshot_sha256,plan_sha256,operator_identity,target_document,result_document,created_at) VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP(6))",p.commandId(),planHash,sha((p.proposerSnapshot()+p.reviewerSnapshot()).getBytes(StandardCharsets.UTF_8)),planHash,p.operator(),PlatformUserCreateInitialization.JSON.writeValueAsString(Map.of("database",p.database(),"serverUuid",p.serverUuid(),"workload",KEY,"baseEpoch",p.baseEpoch()+1,"handoffSha256",p.handoffDigest(),"candidateSha256",p.candidateDigest(),"oldEpoch",p.baseEpoch(),"oldDigest",p.baseDigest())),resultJson);
                update(c,"INSERT INTO pbac_policy_governance_recovery_receipt(recovery_key,command_id,operator_identity,ticket,plan_sha256,server_uuid,base_epoch,candidate_sha256,provision_command_id,proposer_subject_id,reviewer_subject_id,expires_at,result_document) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",KEY,p.commandId(),p.operator(),p.ticket(),planHash,p.serverUuid(),p.baseEpoch()+1,p.candidateDigest(),p.commandId(),p.proposer(),p.reviewer(),utcCivil(p.endsAt()),resultJson);
                audit(c,p,"POLICY_GOVERNANCE_RECOVERY",resultJson);
                PolicyGovernanceRecovery.validateNewSources(c,shared(p),result);
                validateTarget(c,p);validatePlan(p,serverNow(c),true);PlatformUserCreateInitialization.fence(c);
                if(args[0].equals("verify-rollback")) {c.rollback();requireOpen(c);if(!sourceFence(c).equals(before))throw new IllegalStateException("Source/audit/receipt rollback mismatch");c.rollback();System.out.println("PASS: handoff release/head, new sources, audit and immutable receipts rollback atomically");}
                else {c.commit();System.out.println("APPLIED: exact governance handoff 8 to 9 and two finite sources; business candidate 9 to 10 remains unpublished");}
            }catch(Exception failure){c.rollback();throw failure;}
        }
    }
    static void validatePlan(Plan p,Instant now,boolean requireCurrent)throws Exception {
        canonicalUuid(p.commandId());canonicalUuid(p.originalProvisionCommandId());PlatformUserCreateInitialization.text(p.operator(),100);PlatformUserCreateInitialization.text(p.ticket(),200);
        if(p.proposer()!=1481||p.reviewer()!=3289||p.baseEpoch()!=8||!STORED_TIME_ZONE.equals(p.storedTimeZone()))throw new IllegalArgumentException("Exact approved managed actors and storage zone required");
        for(String hash:List.of(p.baseDigest(),p.handoffDigest(),p.candidateDigest(),p.originalReceiptDigest(),p.proposerSnapshot(),p.reviewerSnapshot(),p.runtimeDigest()))if(!hash.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Complete reviewed digests required");
        for(String file:List.of(p.handoffFile(),p.candidateFile()))if(file==null||!Path.of(file).isAbsolute())throw new IllegalArgumentException("Explicit absolute reviewed policy files required");
        if(p.startsAt()==null||p.endsAt()==null||p.startsAt().getNano()!=0||p.endsAt().getNano()!=0||!p.startsAt().isBefore(p.endsAt())||Duration.between(p.startsAt(),p.endsAt()).compareTo(Duration.ofMinutes(30))>0)throw new IllegalArgumentException("Explicit finite lifetime up to 30 minutes required");
        if(requireCurrent&&(now.isBefore(p.startsAt())||!now.isBefore(p.endsAt())))throw new IllegalStateException("Recovery period not current");
    }
    static PolicyRelease readPolicy(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,Path file)throws Exception {if(!file.isAbsolute()||Files.isSymbolicLink(file)||!Files.isRegularFile(file)||Files.size(file)>1_048_576)throw new IllegalArgumentException("Bounded real absolute policy file required");var policy=PlatformUserCreateInitialization.CODEC.decode(Files.readAllBytes(file));policy.compile(registry,Set.of());return policy;}
    static PolicyRelease handoff(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,PolicyRelease active){
        if(active.epoch()!=8)throw new IllegalStateException("Exact old policy epoch required");
        Map<String,String> actions=Map.of("governance-proposer-propose",PolicyPublication.PROPOSE(registry),"governance-proposer-read",PolicyPublication.READ(registry),"governance-reviewer-approve",PolicyPublication.APPROVE(registry),"governance-reviewer-read",PolicyPublication.READ(registry));
        var seen=new HashSet<String>();var next=new ArrayList<Policy>();
        for(var policy:active.policies()){
            if(!actions.containsKey(policy.id())){if(PolicyPublication.ACTIONS(registry).contains(policy.action()))throw new IllegalStateException("Unexpected extra governance control policy");next.add(policy);continue;}
            boolean proposer=policy.id().startsWith("governance-proposer-");long oldSubject=proposer?1301:1481,newSubject=proposer?1481:3289;
            if(!seen.add(policy.id())||!policy.scope().equals(PolicyPublication.PLATFORM)||!policy.action().equals(actions.get(policy.id()))||!policy.resourceType().equals(PolicyPublication.RESOURCE)||policy.effect()!=Effect.ALLOW||!policy.obligations().isEmpty()||!policy.condition().equals(PolicyGovernanceRecovery.condition(oldSubject)))throw new IllegalStateException("Exact original governance mapping required");
            next.add(new Policy(policy.id(),policy.scope(),policy.action(),policy.resourceType(),policy.effect(),PolicyGovernanceRecovery.condition(newSubject),policy.obligations()));
        }
        if(!seen.equals(actions.keySet()))throw new IllegalStateException("Exact four original control policies required");
        return new PolicyRelease(9,next,active.platformConstraints());
    }
    static PolicyRelease candidate(PolicyRelease handoff){
        if(handoff.epoch()!=9||handoff.policies().stream().anyMatch(p->p.action().equals("platform:user:delete")))throw new IllegalStateException("Exact handoff policy and absent delete action required");
        var policies=new ArrayList<>(handoff.policies());policies.add(new Policy("platform-user-eligibility-delete",PolicyPublication.PLATFORM,"platform:user:delete","platform-user",Effect.ALLOW,new Equal(new Attribute(Namespace.ENVIRONMENT,"totpRecency"),new Text("RECENT")),Set.of()));
        return new PolicyRelease(10,policies,handoff.platformConstraints());
    }
    static void validatePolicies(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,PolicyRelease active,PolicyRelease reviewedHandoff,PolicyRelease reviewedCandidate){
        if(!handoff(registry,active).equals(reviewedHandoff))throw new IllegalStateException("Handoff must change only four approved exact actor mappings");
        if(!candidate(reviewedHandoff).equals(reviewedCandidate))throw new IllegalStateException("Business candidate must append only exact approved delete policy");
        PolicyGovernanceRecovery.unchangedControl(registry,reviewedHandoff,reviewedCandidate);
    }
    static PolicyGovernanceRecovery.Plan shared(Plan p){return new PolicyGovernanceRecovery.Plan(p.commandId(),p.operator(),p.ticket(),p.serverUuid(),p.database(),p.proposer(),p.reviewer(),p.baseEpoch()+1,p.handoffDigest(),p.candidateDigest(),p.originalProvisionCommandId(),p.originalReceiptDigest(),p.proposerSnapshot(),p.reviewerSnapshot(),p.runtimeDigest(),p.storedTimeZone(),p.startsAt(),p.endsAt());}
    static String closedRecoveryReceipt(Connection c,String command)throws Exception {
        String json=scalar(c,"SELECT CAST(result_document AS CHAR) FROM pbac_policy_governance_recovery_receipt WHERE recovery_key='PLATFORM_USER_DELETE_8_9' AND command_id=? FOR SHARE",command);
        var entries=PlatformUserCreateInitialization.JSON.readTree(json).path("entries");
        if(entries.size()!=2)throw new IllegalStateException("Original recovery receipt requires two closed sources");
        var roles=new HashSet<Long>();var assignments=new HashSet<Long>();
        for(var e:entries){long role=e.path("roleId").asLong(),assignment=e.path("assignmentId").asLong();if(role<=0||assignment<=0||!roles.add(role)||!assignments.add(assignment))throw new IllegalStateException("Distinct original recovery identities required");
            if(!"0".equals(scalar(c,"SELECT CAST(enabled AS SIGNED) FROM role WHERE id=? FOR SHARE",role))||!"REVOKED".equals(scalar(c,"SELECT status FROM role_assignment WHERE id=? AND role_id=? FOR SHARE",assignment,role))||!"1".equals(scalar(c,"SELECT COUNT(*) FROM pbac_human_policy_governance_lifecycle_receipt WHERE provision_command_id=? AND role_id=? AND assignment_id=? AND operation='REVOKE'",command,role,assignment)))throw new IllegalStateException("Original recovery must be permanently closed before new managed actors");
        }
        return sha(json.getBytes(StandardCharsets.UTF_8));
    }
    static String subject(Connection c,long id)throws Exception{return PolicyGovernanceRecovery.subject(c,id);}
    static void revoke(Connection c,Plan p,String planHash)throws Exception {
        String result=scalar(c,"SELECT CAST(result_document AS CHAR) FROM pbac_policy_governance_recovery_receipt WHERE recovery_key=? AND command_id=? AND plan_sha256=? FOR UPDATE",KEY,p.commandId(),planHash);
        var document=PlatformUserCreateInitialization.JSON.readTree(result);if(document.path("entries").size()!=2)throw new IllegalStateException("Exact recovery sources required");
        for(var entry:document.path("entries")){
            long role=entry.path("roleId").asLong(),assignment=entry.path("assignmentId").asLong(),subject=entry.path("subjectId").asLong();
            String code=scalar(c,"SELECT code FROM role WHERE id=? AND tenant_id IS NULL AND role_level='PLATFORM' FOR UPDATE",role);
            String revocation=UUID.nameUUIDFromBytes((p.commandId()+":revoke:"+role).getBytes(StandardCharsets.UTF_8)).toString();
            if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM pbac_human_policy_governance_lifecycle_receipt WHERE command_id=? AND operation='REVOKE' AND role_id=? AND assignment_id=?",revocation,role,assignment))){
                if(!"REVOKED".equals(scalar(c,"SELECT status FROM role_assignment WHERE id=?",assignment))||!"0".equals(scalar(c,"SELECT CAST(enabled AS SIGNED) FROM role WHERE id=?",role)))throw new IllegalStateException("Revocation replay drift");continue;
            }
            if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM role_assignment WHERE role_id=?",role)))throw new IllegalStateException("Unexpected extra assignment");
            String before=scalar(c,"SELECT CONCAT(a.id,':',a.principal_id,':',a.status,':',r.enabled) FROM role_assignment a JOIN role r ON r.id=a.role_id WHERE a.id=? AND a.principal_id=? AND a.role_id=? AND a.status='ACTIVE' AND r.enabled=TRUE FOR UPDATE",assignment,subject,role);
            update(c,"UPDATE role_assignment SET status='REVOKED' WHERE id=? AND status='ACTIVE'",assignment);
            update(c,"UPDATE role SET enabled=FALSE WHERE id=? AND enabled=TRUE",role);
            String resultJson=PlatformUserCreateInitialization.JSON.writeValueAsString(Map.of("operation","REVOKE","workload",KEY,"recoveryCommandId",p.commandId(),"roleId",role,"assignmentId",assignment,"originalProofOrDelegationExtended",false,"newSubjectsOrActionsCreated",false));
            update(c,"INSERT INTO pbac_human_policy_governance_lifecycle_receipt(command_id,provision_command_id,role_id,assignment_id,role_code,operation,intent_sha256,source_before_sha256,operator_identity,result_document,created_at) VALUES(?,?,?,?,?,'REVOKE',?,?,?,?,UTC_TIMESTAMP(6))",revocation,p.commandId(),role,assignment,code,planHash,sha(before.getBytes(StandardCharsets.UTF_8)),p.operator(),resultJson);
            audit(c,p,"POLICY_GOVERNANCE_RECOVERY_REVOKE",resultJson);
        }
    }
    static void audit(Connection c,Plan p,String event,String json)throws Exception {update(c,"INSERT INTO authorization_audit_log(event_type,actor_user_id,scope_type,module,resource_permission,event_detail,result) VALUES(?,NULL,'PLATFORM','offline-policy-governance',?,?,'SUCCESS')",event,KEY,json);}
    static void validateTarget(Connection c,Plan p)throws Exception {if(!"tiny_web".equals(p.database())||!p.database().equals(scalar(c,"SELECT DATABASE()"))||!p.serverUuid().equals(scalar(c,"SELECT @@server_uuid"))||!p.runtimeDigest().equals(runtimeDigest()))throw new IllegalStateException("Reviewed target or runtime drift");}
    static void requireOpen(Connection c)throws Exception {if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM pbac_policy_governance_recovery_receipt WHERE recovery_key=? FOR UPDATE",KEY)))throw new IllegalStateException("Recovery permanently consumed");}
    static String sourceFence(Connection c)throws Exception {return PolicyGovernanceRecovery.sourceFence(c)+"|"+scalar(c,"SELECT CONCAT((SELECT COUNT(*) FROM pbac_policy_release),':',(SELECT epoch FROM pbac_policy_head WHERE id=1))");}
    static String canonicalUuid(String value){return PolicyGovernanceRecovery.canonicalUuid(value);}
    static String runtimeDigest()throws Exception {MessageDigest digest=MessageDigest.getInstance("SHA-256");digest.update(PolicyGovernanceRecovery.runtimeDigest().getBytes(StandardCharsets.UTF_8));digest.update(SOURCE.toAbsolutePath().toString().getBytes(StandardCharsets.UTF_8));digest.update(Files.readAllBytes(SOURCE));return HexFormat.of().formatHex(digest.digest());}
    /** Business DATETIME values use the runtime stored zone; recovery receipt expires_at is deliberately UTC civil time. */
    static LocalDateTime storedCivil(Instant value){return PolicyGovernanceRecovery.storedCivil(value);}
    static LocalDateTime utcCivil(Instant value){return PolicyGovernanceRecovery.utcCivil(value);}
    static Instant serverNow(Connection c)throws Exception{return PolicyGovernanceRecovery.serverNow(c);}
    static String sha(byte[] bytes)throws Exception{return PlatformUserCreateInitialization.sha(bytes);}
    static String scalar(Connection c,String sql,Object...args)throws Exception{return PlatformUserCreateInitialization.scalar(c,sql,args);}
    static void update(Connection c,String sql,Object...args)throws Exception{PlatformUserCreateInitialization.update(c,sql,args);}
}
