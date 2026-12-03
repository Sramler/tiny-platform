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

/** Offline dev recovery of a separately approved finite governance workload. No policy publishing,
 * authentication factors, old assignment extension, default enrollment or HTTP endpoint. */
public final class AccountSoftDeleteGovernanceRecovery {
    static final String KEY="PLATFORM_ACCOUNT_SOFT_DELETE_11_12";
    static final String STORED_TIME_ZONE="Asia/Shanghai";
    static final Path SOURCE=Path.of("scripts/platform/bootstrap/AccountSoftDeleteGovernanceRecovery.java");
    public record Plan(String commandId,String operator,String ticket,String serverUuid,String database,
        long proposer,long reviewer,long baseEpoch,String baseDigest,String candidateDigest,
        String originalProvisionCommandId,String originalReceiptDigest,String proposerSnapshot,String reviewerSnapshot,
        String runtimeDigest,String storedTimeZone,Instant startsAt,Instant endsAt,long targetUserId,String targetSnapshot) {}
    public static void main(String[] args)throws Exception {
        if(args.length<2 || !Set.of("prepare","verify-rollback","apply","revoke").contains(args[0]))throw new IllegalArgumentException("prepare PLAN PROPOSER REVIEWER EPOCH CANDIDATE START END OPERATOR TICKET ORIGINAL_PROVISION TARGET_USER_ID | verify-rollback PLAN | apply PLAN | revoke PLAN");
        Path file=Path.of(args[1]);String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
        try(Connection c=DriverManager.getConnection("jdbc:mysql://127.0.0.1:3306/tiny_web?serverTimezone=UTC&useSSL=false",Objects.requireNonNullElse(System.getenv("DB_USER"),"root"),password)){
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            if(!"1".equals(scalar(c,"SELECT GET_LOCK('pbac.policy-governance.recovery',0)")))throw new IllegalStateException("Recovery already running");
            c.setAutoCommit(false);
            try {
                PlatformUserCreateInitialization.fence(c);
                if(args[0].equals("prepare")) {
                    if(args.length!=12||Files.exists(file)||Files.isSymbolicLink(file))throw new IllegalArgumentException("Explicit new private plan and complete reviewed inputs required");
                    long proposer=Long.parseLong(args[2]),reviewer=Long.parseLong(args[3]),epoch=Long.parseLong(args[4]);
                    var active=PlatformUserCreateInitialization.active(c);if(epoch!=11||active.epoch()!=epoch)throw new IllegalStateException("Exact expected epoch 11 required");
                    var candidate=PlatformUserCreateInitialization.CODEC.decode(Files.readAllBytes(Path.of(args[5])));candidate.compile(PlatformUserCreateInitialization.registry(c),Set.of());
                    if(candidate.epoch()!=epoch+1)throw new IllegalStateException("Candidate must be next epoch");
                    // Runtime publication independently enforces unchanged control policies; reject drift during preparation too.
                    long target=Long.parseLong(args[11]);
                    validateCandidate(PlatformUserCreateInitialization.registry(c),active.release(),candidate,target);
                    navigationMenus(c);
                    String original=canonicalUuid(args[10]);String originalDigest=originalReceipt(c,original,proposer,reviewer);
                    Plan p=new Plan(UUID.randomUUID().toString(),args[8],args[9],scalar(c,"SELECT @@server_uuid"),scalar(c,"SELECT DATABASE()"),proposer,reviewer,epoch,active.digest(),sha(PlatformUserCreateInitialization.CODEC.encode(candidate)),original,originalDigest,subject(c,proposer),subject(c,reviewer),runtimeDigest(),STORED_TIME_ZONE,Instant.parse(args[6]),Instant.parse(args[7]),target,target(c,target));
                    validatePlan(p,serverNow(c),true);requireOpen(c);c.rollback();
                    Files.createFile(file,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));Files.write(file,PlatformUserCreateInitialization.JSON.writeValueAsBytes(p));System.out.println("PREPARED: explicit finite candidate-bound workload; no writes. planSha256="+sha(Files.readAllBytes(file)));return;
                }
                if(args.length!=2||Files.isSymbolicLink(file)||!Files.isRegularFile(file)||Files.size(file)>65536||!Files.getPosixFilePermissions(file).equals(PosixFilePermissions.fromString("rw-------")))throw new IllegalArgumentException("Bounded private 0600 plan required");
                byte[] bytes=Files.readAllBytes(file);Plan p=PlatformUserCreateInitialization.JSON.readValue(bytes,Plan.class);
                validateTarget(c,p);validatePlan(p,serverNow(c),!args[0].equals("revoke"));
                if(args[0].equals("revoke")){revoke(c,p,sha(bytes));PlatformUserCreateInitialization.fence(c);c.commit();System.out.println("REVOKED: dedicated finite sources permanently closed; original sources unchanged");return;}
                if(!p.targetSnapshot().equals(target(c,p.targetUserId())))throw new IllegalStateException("Test target drift");
                requireOpen(c);var active=PlatformUserCreateInitialization.active(c);
                if(active.epoch()!=p.baseEpoch()||!active.digest().equals(p.baseDigest()))throw new IllegalStateException("Policy head drift");
                if(!subject(c,p.proposer()).equals(p.proposerSnapshot())||!subject(c,p.reviewer()).equals(p.reviewerSnapshot())||!originalReceipt(c,p.originalProvisionCommandId(),p.proposer(),p.reviewer()).equals(p.originalReceiptDigest()))throw new IllegalStateException("Reviewed original identity or receipt drift");
                String before=sourceFence(c);Map<String,Object> result=provision(c,p);
                validateNewSources(c,p,result);
                String resultJson=PlatformUserCreateInitialization.JSON.writeValueAsString(result);
                String planHash=sha(bytes);
                update(c,"INSERT INTO pbac_human_policy_governance_receipt(command_id,intent_sha256,snapshot_sha256,plan_sha256,operator_identity,target_document,result_document,created_at) VALUES(?,?,?,?,?,?,?,UTC_TIMESTAMP(6))",p.commandId(),planHash,sha((p.proposerSnapshot()+p.reviewerSnapshot()).getBytes(StandardCharsets.UTF_8)),planHash,p.operator(),PlatformUserCreateInitialization.JSON.writeValueAsString(Map.of("database",p.database(),"serverUuid",p.serverUuid(),"workload",KEY,"baseEpoch",p.baseEpoch(),"candidateSha256",p.candidateDigest(),"targetUserId",p.targetUserId(),"targetSnapshot",p.targetSnapshot())),resultJson);
                update(c,"INSERT INTO pbac_policy_governance_recovery_receipt(recovery_key,command_id,operator_identity,ticket,plan_sha256,server_uuid,base_epoch,candidate_sha256,provision_command_id,proposer_subject_id,reviewer_subject_id,expires_at,result_document) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",KEY,p.commandId(),p.operator(),p.ticket(),planHash,p.serverUuid(),p.baseEpoch(),p.candidateDigest(),p.commandId(),p.proposer(),p.reviewer(),utcCivil(p.endsAt()),resultJson);
                audit(c,p,"POLICY_GOVERNANCE_RECOVERY",resultJson);
                validateNewSources(c,p,result);
                validateTarget(c,p);validatePlan(p,serverNow(c),true);PlatformUserCreateInitialization.fence(c);
                if(args[0].equals("verify-rollback")) {c.rollback();requireOpen(c);if(!sourceFence(c).equals(before))throw new IllegalStateException("Source/audit/receipt rollback mismatch");c.rollback();System.out.println("PASS: new sources, audit and immutable receipts rollback atomically");}
                else {c.commit();System.out.println("APPLIED: two finite independent sources; no policy release published");}
            }catch(Exception failure){c.rollback();throw failure;}
        }
    }
    static void validatePlan(Plan p,Instant now,boolean requireCurrent)throws Exception {
        if(p.targetUserId()<=0||p.targetUserId()==1481||p.targetUserId()==3289)throw new IllegalArgumentException("Dedicated test target required");
        canonicalUuid(p.commandId());canonicalUuid(p.originalProvisionCommandId());PlatformUserCreateInitialization.text(p.operator(),100);PlatformUserCreateInitialization.text(p.ticket(),200);
        if(p.proposer()!=1481||p.reviewer()!=3289||p.baseEpoch()!=11)throw new IllegalArgumentException("Distinct explicit subjects and exact workload epoch required");
        if(!STORED_TIME_ZONE.equals(p.storedTimeZone()))throw new IllegalArgumentException("Exact reviewed Asia/Shanghai business storage zone required");
        for(String hash:List.of(p.baseDigest(),p.candidateDigest(),p.originalReceiptDigest(),p.proposerSnapshot(),p.reviewerSnapshot(),p.runtimeDigest(),p.targetSnapshot()))if(!hash.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Complete reviewed digests required");
        if(p.startsAt()==null||p.endsAt()==null||p.startsAt().getNano()!=0||p.endsAt().getNano()!=0||!p.startsAt().isBefore(p.endsAt())||Duration.between(p.startsAt(),p.endsAt()).compareTo(Duration.ofMinutes(30))>0)throw new IllegalArgumentException("Explicit finite lifetime up to 30 minutes, second precision required");
        if(requireCurrent && (now.isBefore(p.startsAt())||!now.isBefore(p.endsAt())))throw new IllegalStateException("Explicit recovery period not current");
    }
    static Policy deletionPolicy(long target) {
        if(target<=0||target==1481||target==3289)throw new IllegalArgumentException("Dedicated test target required");
        return new Policy("account-soft-delete-1481-target-"+target,PolicyPublication.PLATFORM,"platform:identity:delete","native-identity",Effect.ALLOW,
            new All(List.of(condition(1481),new Equal(new Attribute(Namespace.RESOURCE,"userId"),new Text(Long.toString(target))),new Equal(new Attribute(Namespace.RESOURCE,"scopeType"),new Text("PLATFORM")),new Equal(new Attribute(Namespace.ENVIRONMENT,"totpRecency"),new Text("RECENT")))),Set.of());
    }
    static void validateCandidate(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,PolicyRelease active,PolicyRelease candidate,long target) {
        if(active.epoch()!=11 || candidate.epoch()!=12)throw new IllegalArgumentException("Exact soft-delete workload epochs required");
        if(active.policies().stream().anyMatch(p->p.action().equals("platform:identity:delete")))throw new IllegalStateException("Delete policy already exists");
        var expected=new ArrayList<Policy>(active.policies());expected.add(deletionPolicy(target));
        if(!candidate.equals(new PolicyRelease(12,expected,active.platformConstraints())))throw new IllegalArgumentException("Only the exact test-target deletion policy may be appended");
        unchangedControl(registry,active,candidate);
    }
    static String target(Connection c,long id)throws Exception {
        if(id<=0||id==1481||id==3289)throw new IllegalArgumentException("Dedicated test target required");
        return scalar(c,"SELECT SHA2(CONCAT(id,':',username,':',user_code,':',identity_revision),256) FROM `user` WHERE id=? AND username LIKE 'identity\\_accept\\_user\\_delete\\_%' AND builtin=FALSE AND enabled=TRUE AND deleted_at IS NULL FOR SHARE",id);
    }
    static void unchangedControl(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry,PolicyRelease active,PolicyRelease candidate){
        var actions=PolicyPublication.ACTIONS(registry);
        if(!new HashSet<>(active.policies().stream().filter(p->actions.contains(p.action())).toList()).equals(new HashSet<>(candidate.policies().stream().filter(p->actions.contains(p.action())).toList()))||!new HashSet<>(active.platformConstraints().stream().filter(p->actions.contains(p.action())).toList()).equals(new HashSet<>(candidate.platformConstraints().stream().filter(p->actions.contains(p.action())).toList())))throw new IllegalStateException("Recovery cannot change control policy");
    }
    static String originalReceipt(Connection c,String id,long proposer,long reviewer)throws Exception {
        String json=scalar(c,"SELECT CAST(result_document AS CHAR) FROM pbac_human_policy_governance_receipt WHERE command_id=? FOR SHARE",id);var entries=PlatformUserCreateInitialization.JSON.readTree(json).path("entries");
        if(entries.size()!=2)throw new IllegalStateException("Original distinct two-subject receipt required");
        var owners=new HashMap<String,Long>();for(var e:entries)owners.put(e.path("governanceRole").asText(),e.path("subjectId").asLong());
        if(!Objects.equals(owners.get("PROPOSER"),proposer)||!Objects.equals(owners.get("REVIEWER"),reviewer))throw new IllegalStateException("Recovery subjects must match explicitly approved original pair");
        return sha(json.getBytes(StandardCharsets.UTF_8));
    }
    static String subject(Connection c,long id)throws Exception {
        String user=scalar(c,"SELECT CONCAT(u.id,':',u.username,':',p.status,':',sp.revision) FROM `user` u JOIN platform_user_profile p ON p.user_id=u.id JOIN user_scope_profile sp ON sp.user_id=u.id AND sp.scope_key='PLATFORM' WHERE u.id=? AND u.enabled=TRUE AND u.account_non_expired=TRUE AND u.account_non_locked=TRUE AND u.credentials_non_expired=TRUE AND p.status='ACTIVE' FOR UPDATE",id);
        // Expose only a digest of material metadata, never secret values. Credentials stay account-owned GLOBAL.
        LocalDateTime credentialNow=storedCivil(serverNow(c));
        String password=scalar(c,"SELECT CONCAT(id,':',credential_generation,':',SHA2(authentication_configuration,256)) FROM user_auth_credential WHERE user_id=? AND authentication_provider='LOCAL' AND authentication_type='PASSWORD' AND realm_key='GLOBAL' AND credential_generation>0 AND JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.password')) IS NOT NULL AND (expires_at IS NULL OR expires_at>?) FOR UPDATE",id,credentialNow);
        String totp=scalar(c,"SELECT CONCAT(id,':',credential_generation,':',SHA2(authentication_configuration,256)) FROM user_auth_credential WHERE user_id=? AND authentication_provider='LOCAL' AND authentication_type='TOTP' AND realm_key='GLOBAL' AND credential_generation>0 AND JSON_EXTRACT(authentication_configuration,'$.activated')=CAST('true' AS JSON) AND JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.secretKey')) IS NOT NULL AND (expires_at IS NULL OR expires_at>?) FOR UPDATE",id,credentialNow);
        String strong=scalar(c,"SELECT GROUP_CONCAT(CONCAT(scope_type,':',token_version,':',token_not_before) ORDER BY scope_type SEPARATOR '|') FROM user_token_security_state WHERE user_id=? AND scope_type IN ('GLOBAL','PLATFORM') AND normalized_tenant_id=0 AND normalized_scope_id=0 AND token_version>0 AND token_not_before IS NOT NULL HAVING COUNT(*)=2",id);
        return sha((user+"|"+password+"|"+totp+"|"+strong).getBytes(StandardCharsets.UTF_8));
    }
    static Map<String,Object> provision(Connection c,Plan p)throws Exception {
        var entries=new ArrayList<Map<String,Object>>();
        for(String kind:List.of("PROPOSER","REVIEWER")){
            long subject=kind.equals("PROPOSER")?p.proposer():p.reviewer();String code="policy-governance-recovery-"+p.commandId().substring(0,8)+"-"+kind.toLowerCase(Locale.ROOT);
            if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM role WHERE tenant_id IS NULL AND BINARY code=BINARY ?",code)))throw new IllegalStateException("New role identity required");
            long role=PlatformUserCreateInitialization.insert(c,"INSERT INTO role(tenant_id,code,name,description,builtin,enabled,role_level) VALUES(NULL,?,?,?,FALSE,TRUE,'PLATFORM')",code,code,"Finite reviewed recovery "+KEY);
            var grants=new ArrayList<Map<String,Object>>();for(String action:kind.equals("PROPOSER")?List.of(PolicyPublication.PROPOSE(PlatformUserCreateInitialization.registry(c)),PolicyPublication.READ(PlatformUserCreateInitialization.registry(c))):List.of(PolicyPublication.APPROVE(PlatformUserCreateInitialization.registry(c)),PolicyPublication.READ(PlatformUserCreateInitialization.registry(c)))){
                long permission=Long.parseLong(scalar(c,"SELECT id FROM permission WHERE tenant_id IS NULL AND enabled=TRUE AND BINARY permission_code=BINARY ? FOR UPDATE",action));
                long generation=Long.parseLong(scalar(c,"SELECT generation FROM pbac_authorization_source_revision WHERE source_kind='PERMISSION' AND source_id=? FOR SHARE",permission));
                long edge=PlatformUserCreateInitialization.insert(c,"INSERT INTO role_permission(tenant_id,role_id,permission_id) VALUES(NULL,?,?)",role,permission);
                byte[] condition=PlatformUserCreateInitialization.CODEC.encodeCondition(condition(subject));
                PlatformUserCreateInitialization.requireLegacySourceModel(c);
                update(c,"INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,0)",edge,new String(condition,StandardCharsets.UTF_8));
                // 426/428 condition hash uses sorted-key compact JSON rather than Codec property ordering.
                String conditionHash=sha(canonicalCondition(subject).getBytes(StandardCharsets.UTF_8));
                grants.add(Map.of("action",action,"resourceType",PolicyPublication.RESOURCE,"permissionId",permission,"permissionGeneration",generation,"relationId",edge,"conditionSha256",conditionHash));
            }
            long assignment=PlatformUserCreateInitialization.insert(c,"INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_by,granted_at) VALUES('USER',?,?,NULL,'PLATFORM',NULL,'ACTIVE',?,?,NULL,UTC_TIMESTAMP(6))",subject,role,storedCivil(p.startsAt()),storedCivil(p.endsAt()));
            var e=new LinkedHashMap<String,Object>();e.put("subjectId",subject);e.put("scopeType","PLATFORM");e.put("scopeId",null);e.put("governanceRole",kind);e.put("roleId",role);e.put("assignmentId",assignment);e.put("grants",grants);e.put("navigationMenuIds",provisionNavigation(c,role));entries.add(e);
        }
        return Map.of("commandId",p.commandId(),"sourceKind","NEW_HUMAN_POLICY_GOVERNANCE_ENTITLEMENT","entries",entries);
    }
    /** The finite source must include its explicit UI entry; ordinary mutation is deliberately blocked. */
    static List<Long> navigationMenus(Connection c)throws Exception {
        long page=Long.parseLong(scalar(c,"SELECT m.id FROM menu m JOIN menu parent ON parent.id=m.parent_id WHERE m.tenant_id IS NULL AND m.resource_level='PLATFORM' AND m.path='/platform/policies' AND m.type=1 AND m.enabled=TRUE AND m.hidden=FALSE AND parent.tenant_id IS NULL AND parent.resource_level='PLATFORM' AND parent.path='/system' AND parent.type=0 AND parent.parent_id IS NULL AND parent.enabled=TRUE AND parent.hidden=FALSE FOR SHARE"));
        long parent=Long.parseLong(scalar(c,"SELECT parent_id FROM menu WHERE id=? FOR SHARE",page));
        if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM menu_permission_requirement WHERE menu_id=?",page)) || !"1".equals(scalar(c,"SELECT COUNT(*) FROM menu_permission_requirement mr JOIN permission p ON p.id=mr.permission_id WHERE mr.menu_id=? AND mr.tenant_id IS NULL AND mr.requirement_group=0 AND mr.negated=FALSE AND p.tenant_id IS NULL AND p.enabled=TRUE AND p.permission_code='platform:policy:read'",page)))throw new IllegalStateException("Exact policy-read page dependency required");
        // The directory keeps its existing own requirement; selected descendants use the
        // existing STRUCTURAL_ANCESTOR projection, never a new business grant.
        if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM menu_permission_requirement WHERE menu_id=?",parent)) || !"1".equals(scalar(c,"SELECT COUNT(*) FROM menu_permission_requirement mr JOIN permission p ON p.id=mr.permission_id WHERE mr.menu_id=? AND mr.tenant_id IS NULL AND mr.requirement_group=0 AND mr.negated=FALSE AND p.permission_code='system:tenant:list'",parent)))throw new IllegalStateException("Unexpected directory dependency");
        return List.of(parent,page);
    }
    static List<Long> provisionNavigation(Connection c,long role)throws Exception {
        var menus=navigationMenus(c);
        for(long menu:menus)update(c,"INSERT INTO role_navigation_grant(role_id,carrier_type,carrier_id,created_at,created_by) VALUES(?,'MENU',?,CURRENT_TIMESTAMP(6),NULL)",role,menu);
        return menus;
    }
    /** Verify the actual persisted source graph before and after immutable receipt writes. */
    static void validateNewSources(Connection c,Plan p,Map<String,Object> result)throws Exception {
        var entries=PlatformUserCreateInitialization.JSON.valueToTree(result).path("entries");
        if(entries.size()!=2)throw new IllegalStateException("Exactly two new recovery sources required");
        var kinds=new HashSet<String>();var roles=new HashSet<Long>();var assignments=new HashSet<Long>();
        for(var entry:entries){
            String kind=entry.path("governanceRole").asText();long subject=entry.path("subjectId").asLong(),role=entry.path("roleId").asLong(),assignment=entry.path("assignmentId").asLong();
            long expected=kind.equals("PROPOSER")?p.proposer():kind.equals("REVIEWER")?p.reviewer():-1;
            if(subject!=expected||!kinds.add(kind)||!roles.add(role)||!assignments.add(assignment)||!entry.path("scopeType").asText().equals("PLATFORM")||!entry.path("scopeId").isNull())throw new IllegalStateException("Recovery source owner or scope mismatch");
            String code="policy-governance-recovery-"+p.commandId().substring(0,8)+"-"+kind.toLowerCase(Locale.ROOT);
            if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM role WHERE id=? AND tenant_id IS NULL AND BINARY code=BINARY ? AND role_level='PLATFORM' AND enabled=TRUE AND builtin=FALSE",role,code)))throw new IllegalStateException("New role definition drift");
            if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM role_assignment WHERE role_id=?",role))||!"1".equals(scalar(c,"SELECT COUNT(*) FROM role_assignment WHERE id=? AND role_id=? AND principal_id=? AND principal_type='USER' AND tenant_id IS NULL AND scope_type='PLATFORM' AND scope_id IS NULL AND status='ACTIVE' AND start_time=? AND end_time=?",assignment,role,subject,storedCivil(p.startsAt()),storedCivil(p.endsAt()))))throw new IllegalStateException("New assignment boundary drift");
            var menus=navigationMenus(c);
            if(!PlatformUserCreateInitialization.JSON.valueToTree(menus).equals(entry.path("navigationMenuIds")) || !"2".equals(scalar(c,"SELECT COUNT(*) FROM role_navigation_grant WHERE role_id=?",role)))throw new IllegalStateException("Finite navigation receipt mismatch");
            for(long menu:menus)if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM role_navigation_grant WHERE role_id=? AND carrier_type='MENU' AND carrier_id=?",role,menu)))throw new IllegalStateException("Finite navigation source missing");
            generation(c,"ROLE",role,1);generation(c,"ASSIGNMENT",assignment,1);
            var expectedActions=kind.equals("PROPOSER")?Set.of(PolicyPublication.PROPOSE(PlatformUserCreateInitialization.registry(c)),PolicyPublication.READ(PlatformUserCreateInitialization.registry(c))):Set.of(PolicyPublication.APPROVE(PlatformUserCreateInitialization.registry(c)),PolicyPublication.READ(PlatformUserCreateInitialization.registry(c)));
            var actualActions=new HashSet<String>();var edges=new HashSet<Long>();var conditions=entry.path("grants");
            if(conditions.size()!=2||!"2".equals(scalar(c,"SELECT COUNT(*) FROM role_permission WHERE role_id=?",role)))throw new IllegalStateException("Exactly original two recovery effects required");
            for(var grant:conditions){
                long permission=grant.path("permissionId").asLong(),edge=grant.path("relationId").asLong();String action=grant.path("action").asText();
                if(!expectedActions.contains(action)||!actualActions.add(action)||!edges.add(edge)||!PolicyPublication.RESOURCE.equals(grant.path("resourceType").asText())||!sha(canonicalCondition(subject).getBytes(StandardCharsets.UTF_8)).equals(grant.path("conditionSha256").asText()))throw new IllegalStateException("Recovery effect metadata drift");
                generation(c,"PERMISSION",permission,grant.path("permissionGeneration").asLong());generation(c,"ROLE_PERMISSION",edge,1);generation(c,"CONDITION",edge,1);
                if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE rp.id=? AND rp.role_id=? AND rp.permission_id=? AND rp.tenant_id IS NULL AND p.tenant_id IS NULL AND p.enabled=TRUE AND BINARY p.permission_code=BINARY ?",edge,role,permission,action)))throw new IllegalStateException("Recovery effect source changed");
                String document=scalar(c,"SELECT condition_document FROM pbac_grant_condition WHERE role_permission_id=? AND revision=0 FOR SHARE",edge);
                if(!condition(subject).equals(PlatformUserCreateInitialization.CODEC.decodeCondition(document.getBytes(StandardCharsets.UTF_8))))throw new IllegalStateException("Recovery subject condition changed");
            }
            if(!actualActions.equals(expectedActions))throw new IllegalStateException("Recovery action set drift");
        }
    }
    static void generation(Connection c,String kind,long id,long expected)throws Exception {
        if(id<=0||expected<=0||!Long.toString(expected).equals(scalar(c,"SELECT generation FROM pbac_authorization_source_revision WHERE source_kind=? AND source_id=? FOR SHARE",kind,id)))throw new IllegalStateException("Recovery source generation drift");
    }
    static Condition condition(long subject){return new Equal(new Attribute(Namespace.SUBJECT,"id"),new Text(Long.toString(subject)));}
    static String canonicalCondition(long subject){return "{\"attribute\":{\"name\":\"id\",\"namespace\":\"SUBJECT\"},\"expected\":{\"kind\":\"text\",\"value\":\""+subject+"\"},\"kind\":\"equal\"}";}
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
    static void requireOpen(Connection c)throws Exception {
        String prior=scalar(c,"SELECT CAST(result_document AS CHAR) FROM pbac_policy_governance_recovery_receipt WHERE recovery_key='PLATFORM_ACCOUNT_ADMINISTRATION_10_11_ACCEPTANCE' FOR SHARE");
        var entries=PlatformUserCreateInitialization.JSON.readTree(prior).path("entries");
        if(entries.size()!=2)throw new IllegalStateException("Prior recovery receipt required");
        for(var entry:entries){
            long role=entry.path("roleId").asLong(),assignment=entry.path("assignmentId").asLong();
            if(!"1".equals(scalar(c,"SELECT COUNT(*) FROM role r JOIN role_assignment a ON a.role_id=r.id WHERE r.id=? AND a.id=? AND r.enabled=FALSE AND a.status='REVOKED'",role,assignment)) || !"1".equals(scalar(c,"SELECT COUNT(*) FROM pbac_human_policy_governance_lifecycle_receipt WHERE operation='REVOKE' AND role_id=? AND assignment_id=?",role,assignment)))throw new IllegalStateException("Prior recovery must remain permanently revoked");
        }
if(!"0".equals(scalar(c,"SELECT COUNT(*) FROM pbac_policy_governance_recovery_receipt WHERE recovery_key=? FOR UPDATE",KEY)))throw new IllegalStateException("Recovery permanently consumed");}
    static String sourceFence(Connection c)throws Exception {return scalar(c,"SELECT CONCAT((SELECT COUNT(*) FROM role),':',(SELECT COUNT(*) FROM role_assignment),':',(SELECT COUNT(*) FROM role_permission),':',(SELECT COUNT(*) FROM pbac_grant_condition),':',(SELECT COUNT(*) FROM role_navigation_grant),':',(SELECT COUNT(*) FROM pbac_authorization_source_revision),':',(SELECT COUNT(*) FROM authorization_audit_log),':',(SELECT COUNT(*) FROM pbac_human_policy_governance_receipt),':',(SELECT COUNT(*) FROM pbac_policy_governance_recovery_receipt))");}
    static String canonicalUuid(String value){if(value==null||!UUID.fromString(value).toString().equals(value))throw new IllegalArgumentException("Canonical UUID required");return value;}
    static String runtimeDigest()throws Exception {MessageDigest digest=MessageDigest.getInstance("SHA-256");digest.update(PlatformUserCreateInitialization.runtimeDigest().getBytes(StandardCharsets.UTF_8));digest.update(SOURCE.toAbsolutePath().toString().getBytes(StandardCharsets.UTF_8));digest.update(Files.readAllBytes(SOURCE));return HexFormat.of().formatHex(digest.digest());}
    /** Business DATETIME values use the runtime stored zone; recovery receipt expires_at is deliberately UTC civil time. */
    static LocalDateTime storedCivil(Instant value){return LocalDateTime.ofInstant(value,ZoneId.of(STORED_TIME_ZONE));}
    static LocalDateTime utcCivil(Instant value){return LocalDateTime.ofInstant(value,ZoneOffset.UTC);}
    static Instant serverNow(Connection c)throws Exception{return Instant.parse(scalar(c,"SELECT DATE_FORMAT(UTC_TIMESTAMP(6),'%Y-%m-%dT%H:%i:%s.%fZ')"));}
    static String sha(byte[] bytes)throws Exception{return PlatformUserCreateInitialization.sha(bytes);}
    static String scalar(Connection c,String sql,Object...args)throws Exception{return PlatformUserCreateInitialization.scalar(c,sql,args);}
    static void update(Connection c,String sql,Object...args)throws Exception{PlatformUserCreateInitialization.update(c,sql,args);}
}
