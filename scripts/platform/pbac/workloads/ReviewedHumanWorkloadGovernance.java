import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.sql.DataSource;
import jakarta.persistence.EntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import com.tiny.platform.accesscontrol.application.pbac.WorkloadSourceGovernance;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

/** Reviewed stopped-writer installation only. No HTTP, startup hook, credential or service-source issuance. */
public final class ReviewedHumanWorkloadGovernance {
    public record LiveState(ReviewedWorkloadRegistration.TargetBinding target,String runtimeSha256,String registryVersion) {}
    public interface LiveFence { LiveState recheck(); }
    public record GrantEntry(long bindingId,String action,String resourceType,String receiptId) {}
    public record Entry(long subjectId,long roleId,long assignmentId,String roleCode,long roleGeneration,String assignmentSha256,List<GrantEntry> grants,Set<String> navigationKeys,String navigationRevision) { public Entry { grants=List.copyOf(grants);navigationKeys=Set.copyOf(navigationKeys); } }
    public record Receipt(String kind,UUID commandId,String inputSha256,List<Entry> entries) {
        public Receipt { entries=List.copyOf(entries); }
    }
    private static final String KIND="HUMAN_WORKLOAD_GOVERNANCE_V1";
    private static final Scope PLATFORM=new Scope(ScopeKind.PLATFORM,"platform");
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final Supplier<OperationRegistry> registries;
    private final OfflineHumanWorkloadGovernanceAudit audit;
    private final EntityManager entity;
    private final Clock clock;
    private final ZoneId zone;
    private final tools.jackson.databind.ObjectMapper mapper=new tools.jackson.databind.ObjectMapper();
    private final PolicyReleaseCodec codec=new PolicyReleaseCodec();
    public ReviewedHumanWorkloadGovernance(DataSource ds,PlatformTransactionManager tm,Supplier<OperationRegistry> registries,
            OfflineHumanWorkloadGovernanceAudit audit,EntityManager entity,Clock clock,ZoneId zone) {
        if(!(tm instanceof org.springframework.orm.jpa.JpaTransactionManager jpa)||jpa.getDataSource()!=ds
                ||jpa.getEntityManagerFactory()!=entity.getEntityManagerFactory()||!org.springframework.aop.support.AopUtils.isAopProxy(audit))
            throw new IllegalArgumentException("Same datasource, EMF, JpaTM and mandatory audit proxy required");
        this.jdbc=new JdbcTemplate(ds);this.tx=new TransactionTemplate(tm);tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(30);
        this.registries=Objects.requireNonNull(registries);this.audit=audit;this.entity=entity;this.clock=Objects.requireNonNull(clock);this.zone=Objects.requireNonNull(zone);
    }
    /** Preview and apply share exactly one transaction body. Rollback mode does not issue usable authority. */
    public Receipt provision(ReviewedHumanWorkloadGovernancePlan.Plan plan,Duration approvedMaximum,LiveFence fence,boolean rollbackOnly) {
        independent();return tx.execute(status->{
            if(rollbackOnly)status.setRollbackOnly();
            var registry=registries.get();ReviewedHumanWorkloadGovernancePlan.validate(plan,registry,clock.instant(),approvedMaximum);
            check(plan.target(),plan.runtimeSha256(),plan.registryVersion(),fence);requireProvisionWindow(plan.startsAt(),plan.endsAt(),clock.instant(),rollbackOnly);
            String input=hash(mapper.writeValueAsString(plan));
            // Permanent command tombstone: even a revoked original command can never provision again.
            if(!jdbc.queryForList("SELECT command_id FROM pbac_human_policy_governance_receipt WHERE command_id=? FOR UPDATE",plan.commandId().toString()).isEmpty())
                throw new IllegalStateException("Provision command permanently consumed");
            for(var actor:List.of(plan.proposer(),plan.reviewer()).stream().sorted(Comparator.comparingLong(ReviewedHumanWorkloadGovernancePlan.Actor::userId)).toList())
                if(!actor.snapshotSha256().equals(actorSnapshotHeld(actor.userId())))throw new IllegalStateException("Reviewed platform subject changed");
            var entries=List.of(create(plan,plan.proposer(),plan.proposerCapabilities(),"proposer",registry),
                    create(plan,plan.reviewer(),plan.reviewerCapabilities(),"reviewer",registry));
            var receipt=new Receipt(KIND,plan.commandId(),input,entries);
            one(jdbc.update("INSERT INTO pbac_human_policy_governance_receipt(command_id,intent_sha256,snapshot_sha256,plan_sha256,operator_identity,target_document,result_document,created_at) VALUES(?,?,?,?,?,?,?,?)",
                    plan.commandId().toString(),input,hash(plan.proposer().snapshotSha256()+plan.reviewer().snapshotSha256()),input,plan.target().operatorIdentity(),
                    mapper.writeValueAsString(plan),mapper.writeValueAsString(receipt),civil(clock.instant())),"Installation receipt");
            audit.append(plan.target().operatorIdentity(),input,"PROVISION",plan.target(),receipt);entity.flush();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public void beforeCommit(boolean readOnly){
                check(plan.target(),plan.runtimeSha256(),plan.registryVersion(),fence);requireProvisionWindow(plan.startsAt(),plan.endsAt(),clock.instant(),false);
            }});
            requireProvisionWindow(plan.startsAt(),plan.endsAt(),clock.instant(),rollbackOnly);
            return receipt;
        });
    }
    /** Revoke binds the immutable original receipt, not current role lookup or a replacement assignment. Expiry never blocks cleanup. */
    public Receipt revoke(UUID provisionId,String expectedInputSha256,ReviewedWorkloadRegistration.TargetBinding target,
            String runtimeSha256,String registryVersion,LiveFence fence,boolean rollbackOnly) {
        independent();return tx.execute(status->{
            check(target,runtimeSha256,registryVersion,fence);
            var rows=jdbc.queryForList("SELECT plan_sha256,target_document,result_document FROM pbac_human_policy_governance_receipt WHERE command_id=? FOR UPDATE",provisionId.toString());
            if(rows.size()!=1||!Objects.equals(expectedInputSha256,rows.getFirst().get("plan_sha256")))throw new IllegalStateException("Exact original provision receipt required");
            var originalTarget=mapper.treeToValue(mapper.readTree(rows.getFirst().get("target_document").toString()).path("target"),ReviewedWorkloadRegistration.TargetBinding.class);
            if(!Objects.equals(originalTarget.environment(),target.environment())||!Objects.equals(originalTarget.database(),target.database())
                    ||!Objects.equals(originalTarget.serverUuid(),target.serverUuid())||!Objects.equals(originalTarget.namespace(),target.namespace())
                    ||!Objects.equals(originalTarget.deploymentUid(),target.deploymentUid()))throw new IllegalStateException("Original installation deployment changed");
            Receipt receipt=decodeReceipt(provisionId,expectedInputSha256,rows.getFirst().get("result_document").toString());
            boolean changed=false;
            for(var entry:receipt.entries().stream().sorted(Comparator.comparingLong(Entry::roleId)).toList())changed|=revokeHeld(receipt,entry,target);
            if(changed)audit.append(target.operatorIdentity(),expectedInputSha256,"REVOKE",target,receipt);entity.flush();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public void beforeCommit(boolean readOnly){check(target,runtimeSha256,registryVersion,fence);}});
            if(rollbackOnly)status.setRollbackOnly();return receipt;
        });
    }
    /** Caller must establish the same stopped-writer fence before collecting review input. No password/factor material. */
    public String actorSnapshot(long subject,ReviewedWorkloadRegistration.TargetBinding target,String runtime,String version,LiveFence fence) {
        independent();return tx.execute(status->{check(target,runtime,version,fence);String value=actorSnapshotHeld(subject);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){public void beforeCommit(boolean readOnly){check(target,runtime,version,fence);}});return value;});
    }
    private String actorSnapshotHeld(long subject) {
        var rows=jdbc.queryForList("SELECT u.id,u.username,u.identity_revision,p.id platform_profile_id,p.revision platform_revision,p.status,sp.revision FROM `user` u JOIN platform_user_profile p ON p.user_id=u.id JOIN user_scope_profile sp ON sp.user_id=u.id AND sp.scope_key='PLATFORM' WHERE u.id=? AND u.deleted_at IS NULL AND u.enabled=TRUE AND u.account_non_expired=TRUE AND u.account_non_locked=TRUE AND u.credentials_non_expired=TRUE AND p.status='ACTIVE' FOR UPDATE",subject);
        if(rows.size()!=1)throw new IllegalStateException("Current active platform account required");
        var strong=jdbc.queryForList("SELECT scope_type,token_version,CAST(token_not_before AS CHAR) cutoff FROM user_token_security_state WHERE user_id=? AND scope_type IN ('GLOBAL','PLATFORM') AND normalized_tenant_id=0 AND normalized_scope_id=0 AND token_version>0 AND token_not_before IS NOT NULL ORDER BY scope_type FOR UPDATE",subject);
        if(strong.size()!=2)throw new IllegalStateException("Current global and platform credential generations required");
        var credentials=jdbc.queryForList("SELECT id,authentication_provider,authentication_type,realm_key,credential_generation,SHA2(authentication_configuration,256) material_sha256,CAST(expires_at AS CHAR) expires_at FROM user_auth_credential WHERE user_id=? ORDER BY id FOR UPDATE",subject);
        return hash(mapper.writeValueAsString(List.of(new TreeMap<>(rows.getFirst()),strong,credentials)));
    }
    private Entry create(ReviewedHumanWorkloadGovernancePlan.Plan plan,ReviewedHumanWorkloadGovernancePlan.Actor actor,
            List<ReviewedHumanWorkloadGovernancePlan.Capability> capabilities,String side,OperationRegistry registry) {
        String code="hwg-"+plan.commandId()+"-"+(side.equals("proposer")?"p":"r");
        long role=insert("INSERT INTO role(tenant_id,code,name,description,builtin,enabled,role_level) VALUES(NULL,?,?,?,FALSE,TRUE,'PLATFORM')",code,code,"Reviewed human workload governance; ticket retained in immutable receipt");
        var grants=new ArrayList<GrantEntry>();
        for(var cap:capabilities) {
            var permissions=jdbc.queryForList("SELECT id FROM permission WHERE tenant_id IS NULL AND enabled=TRUE AND BINARY permission_code=BINARY ? FOR SHARE",Long.class,cap.action());
            if(permissions.size()!=1)throw new IllegalStateException("Exact current platform permission required");
            long binding=insert("INSERT INTO role_permission(tenant_id,role_id,permission_id) VALUES(NULL,?,?)",role,permissions.getFirst());
            Condition condition=new All(List.of(equal(Namespace.SUBJECT,"id",Long.toString(actor.userId())),equal(Namespace.RESOURCE,"principalId",plan.workload()),
                    equal(Namespace.RESOURCE,"targetScopeType",plan.governedScope().kind().name()),equal(Namespace.RESOURCE,"targetScopeId",plan.governedScope().id())));
            registry.requireAction(cap.action()).attributeSchema().validate(condition);
            one(jdbc.update("INSERT INTO pbac_grant_condition(role_permission_id,condition_document,revision) VALUES(?,?,0)",binding,new String(codec.encodeCondition(condition),StandardCharsets.UTF_8)),"Explicit source condition");
            String command=UUID.nameUUIDFromBytes((plan.commandId()+":"+side+":"+cap.executionPoint()).getBytes(StandardCharsets.UTF_8)).toString();
            boolean ceiling=Set.of(WorkloadSourceGovernance.PROPOSE,WorkloadSourceGovernance.APPROVE).contains(cap.executionPoint());
            JdbcSourceAuthorizationStore.activateWithGrantLimitsAndFields(jdbc,registry,binding,PLATFORM,cap.action(),cap.resourceType(),null,command,plan.target().headEpoch(),civil(clock.instant()),ceiling?plan.grantLimits():null,null);
            var proof=JdbcSourceAuthorizationStore.current(jdbc,binding,PLATFORM,cap.action(),cap.resourceType());
            grants.add(new GrantEntry(binding,cap.action(),cap.resourceType(),proof.receiptId()));
        }
        var selection=side.equals("proposer")?plan.proposerNavigation():plan.reviewerNavigation();
        var navigation=new com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcRoleNavigationStore(jdbc);
        var catalog=navigation.catalog("PLATFORM",null);
        validateNavigation(catalog,selection,capabilities);
        var saved=navigation.applyDelta(role,"PLATFORM",null,"0",selection.catalogRevision(),selection.selectedKeys(),Set.of(),actor.userId());
        long assignment=insert("INSERT INTO role_assignment(principal_type,principal_id,role_id,tenant_id,scope_type,scope_id,status,start_time,end_time,granted_by,granted_at) VALUES('USER',?,?,NULL,'PLATFORM',NULL,'ACTIVE',?,?,NULL,?)",actor.userId(),role,civil(plan.startsAt()),civil(plan.endsAt()),civil(clock.instant()));
        long roleGeneration=jdbc.queryForObject("SELECT generation FROM pbac_authorization_source_revision WHERE source_kind='ROLE' AND source_id=? FOR SHARE",Long.class,role);
        return new Entry(actor.userId(),role,assignment,code,roleGeneration,assignmentHash(assignment),List.copyOf(grants),saved.selectedKeys(),saved.revision());
    }
    private boolean revokeHeld(Receipt receipt,Entry entry,ReviewedWorkloadRegistration.TargetBinding target) {
        var roles=jdbc.queryForList("SELECT code,enabled FROM role WHERE id=? AND tenant_id IS NULL AND role_level='PLATFORM' FOR UPDATE",entry.roleId());
        var assignments=jdbc.queryForList("SELECT id,principal_id,status FROM role_assignment WHERE role_id=? FOR UPDATE",entry.roleId());
        if(roles.size()!=1||!entry.roleCode().equals(roles.getFirst().get("code"))||assignments.size()!=1
                ||number(assignments.getFirst(),"id")!=entry.assignmentId()||number(assignments.getFirst(),"principal_id")!=entry.subjectId())throw new IllegalStateException("Receipt-owned source graph drift");
        String command=UUID.nameUUIDFromBytes((receipt.commandId()+":revoke:"+entry.roleId()).getBytes(StandardCharsets.UTF_8)).toString();
        var prior=jdbc.queryForList("SELECT provision_command_id,intent_sha256,result_document FROM pbac_human_policy_governance_lifecycle_receipt WHERE command_id=? AND operation='REVOKE' AND role_id=? AND assignment_id=? FOR UPDATE",command,entry.roleId(),entry.assignmentId());
        if(!prior.isEmpty()) {
            var original=prior.getFirst();
            if(!receipt.commandId().toString().equals(original.get("provision_command_id"))||!receipt.inputSha256().equals(original.get("intent_sha256"))
                    ||!entry.equals(mapper.readValue(original.get("result_document").toString(),Entry.class)))throw new IllegalStateException("Original revoke receipt changed");
            if(!Boolean.FALSE.equals(roles.getFirst().get("enabled"))||!"REVOKED".equals(assignments.getFirst().get("status")))throw new IllegalStateException("Revoked source state drift");
            for(var grant:entry.grants())if(!jdbc.queryForList("SELECT role_permission_id FROM pbac_source_authorization WHERE role_permission_id=? FOR SHARE",grant.bindingId()).isEmpty())throw new IllegalStateException("Revoked activation restored");
            var nav=navSnapshot(entry.roleId());if(!nav.selectedKeys().isEmpty()||!nav.revision().equals(Long.toString(Long.parseLong(entry.navigationRevision())+1)))throw new IllegalStateException("Revoked navigation restored");
            return false;
        }
        if(!Boolean.TRUE.equals(roles.getFirst().get("enabled"))||!"ACTIVE".equals(assignments.getFirst().get("status")))throw new IllegalStateException("Unreceipted lifecycle change");
        if(!entry.assignmentSha256().equals(assignmentHash(entry.assignmentId()))
                ||entry.roleGeneration()!=jdbc.queryForObject("SELECT generation FROM pbac_authorization_source_revision WHERE source_kind='ROLE' AND source_id=? FOR SHARE",Long.class,entry.roleId()))
            throw new IllegalStateException("Original assignment/role generation or scope changed");
        var bindings=jdbc.queryForList("SELECT id FROM role_permission WHERE role_id=? ORDER BY id FOR UPDATE",Long.class,entry.roleId());
        if(!new HashSet<>(bindings).equals(entry.grants().stream().map(GrantEntry::bindingId).collect(java.util.stream.Collectors.toSet())))throw new IllegalStateException("Receipt-owned binding set drift");
        for(var grant:entry.grants())if(!grant.receiptId().equals(JdbcSourceAuthorizationStore.current(jdbc,grant.bindingId(),PLATFORM,grant.action(),grant.resourceType()).receiptId()))throw new IllegalStateException("Original activation changed");
        var nav=navSnapshot(entry.roleId());
        if(!nav.selectedKeys().equals(entry.navigationKeys())||!nav.revision().equals(entry.navigationRevision()))throw new IllegalStateException("Receipt navigation drift");
        for(String key:new TreeSet<>(entry.navigationKeys())){var parts=key.split(":");one(jdbc.update("DELETE FROM role_navigation_grant WHERE role_id=? AND carrier_type=? AND carrier_id=?",entry.roleId(),parts[0],Long.parseLong(parts[1])),"Exact owned navigation revoke");}
        one(jdbc.update("UPDATE role_navigation_revision SET revision=revision+1 WHERE role_id=? AND revision=?",entry.roleId(),Long.parseLong(entry.navigationRevision())),"Navigation revoke revision");
        long generation=jdbc.queryForObject("SELECT generation FROM pbac_authorization_source_revision WHERE source_kind='ASSIGNMENT' AND source_id=? FOR UPDATE",Long.class,entry.assignmentId());
        for(var grant:entry.grants())one(jdbc.update("DELETE FROM pbac_source_authorization WHERE role_permission_id=? AND receipt_id=?",grant.bindingId(),grant.receiptId()),"Exact activation revoke");
        one(jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=? AND status='ACTIVE'",entry.assignmentId()),"Exact assignment revoke");
        one(jdbc.update("UPDATE role SET enabled=FALSE WHERE id=? AND enabled=TRUE",entry.roleId()),"Exact role disable");
        if(jdbc.queryForObject("SELECT generation FROM pbac_authorization_source_revision WHERE source_kind='ASSIGNMENT' AND source_id=? FOR SHARE",Long.class,entry.assignmentId())<=generation)throw new IllegalStateException("Revoke did not advance source generation");
        one(jdbc.update("INSERT INTO pbac_human_policy_governance_lifecycle_receipt(command_id,provision_command_id,role_id,assignment_id,role_code,operation,intent_sha256,source_before_sha256,operator_identity,result_document,created_at) VALUES(?,?,?,?,?,'REVOKE',?,?,?,?,?)",
                command,receipt.commandId().toString(),entry.roleId(),entry.assignmentId(),entry.roleCode(),receipt.inputSha256(),hash(mapper.writeValueAsString(entry)),target.operatorIdentity(),mapper.writeValueAsString(entry),civil(clock.instant())),"Permanent revoke tombstone");
        return true;
    }
    public com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcRoleNavigationStore.Snapshot navigationSnapshot(ReviewedWorkloadRegistration.TargetBinding target,String runtime,String version,LiveFence fence) {
        independent();return tx.execute(status->{check(target,runtime,version,fence);var catalog=new com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcRoleNavigationStore(jdbc).catalog("PLATFORM",null);return new com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcRoleNavigationStore.Snapshot("0",catalog.revision(),catalog.nodes(),Set.of());});
    }
    private record OwnedNavigation(String revision,Set<String> selectedKeys) {}
    /** Revocation checks original ownership, never depends on the later mutable catalog. */
    private OwnedNavigation navSnapshot(long role){
        var revisions=jdbc.queryForList("SELECT revision FROM role_navigation_revision WHERE role_id=? FOR UPDATE",Long.class,role);
        if(revisions.size()!=1)throw new IllegalStateException("Owned navigation revision missing");
        var keys=new TreeSet<String>();jdbc.query("SELECT carrier_type,carrier_id FROM role_navigation_grant WHERE role_id=? ORDER BY carrier_type,carrier_id FOR UPDATE",rs->{keys.add(rs.getString(1)+":"+rs.getLong(2));},role);
        return new OwnedNavigation(Long.toString(revisions.getFirst()),Set.copyOf(keys));
    }
    private void validateNavigation(com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog catalog,ReviewedHumanWorkloadGovernancePlan.Navigation selection,List<ReviewedHumanWorkloadGovernancePlan.Capability> capabilities){
        if(!catalog.revision().equals(selection.catalogRevision()))throw new IllegalStateException("Reviewed navigation catalog changed");
        catalog.validateSelection(selection.selectedKeys());
        var permissions=new HashMap<Long,String>();
        for(var node:catalog.nodes())if(selection.selectedKeys().contains(node.key())&&!node.kind().equals("DIRECTORY")&&!node.accountBaseline())for(var requirement:node.requirements()){
            var actions=jdbc.queryForList("SELECT permission_code FROM permission WHERE id=? AND tenant_id IS NULL AND enabled=TRUE FOR SHARE",String.class,requirement.permissionId());
            if(actions.size()!=1)throw new IllegalStateException("Current platform permission required");permissions.put(requirement.permissionId(),actions.getFirst());
        }
        validateNavigationRequirements(catalog,selection,capabilities.stream().map(ReviewedHumanWorkloadGovernancePlan.Capability::action).collect(java.util.stream.Collectors.toSet()),permissions);
    }
    static void validateNavigationRequirements(com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog catalog,ReviewedHumanWorkloadGovernancePlan.Navigation selection,Set<String> allowed,Map<Long,String> permissions){
        if(!catalog.revision().equals(selection.catalogRevision()))throw new IllegalStateException("Reviewed catalog drift");catalog.validateSelection(selection.selectedKeys());
        for(var node:catalog.nodes())if(selection.selectedKeys().contains(node.key())) {
            // Same structural semantics as RoleNavigationGrants.prove; directory permissions are not business grants.
            if(node.kind().equals("DIRECTORY")||node.accountBaseline())continue;
            if(node.requirements().isEmpty()||node.requirements().stream().noneMatch(r->!r.negated()))throw new IllegalStateException("Explicit business requirement required");
            if(!node.businessIssue().isEmpty())throw new IllegalStateException("Navigation dependency is incomplete");
            var requirements=new ArrayList<com.tiny.platform.infrastructure.auth.resource.pbac.NavigationRequirementRows.Requirement>();
            var states=new HashMap<String,NavigationDependencyProjection.State>();
            for(var requirement:node.requirements()){
                if(requirement.fixedGrantCondition()!=null)throw new IllegalStateException("Fixed navigation condition requires separate review");
                String action=permissions.get(requirement.permissionId());if(action==null)throw new IllegalStateException("Permission missing");
                requirements.add(new com.tiny.platform.infrastructure.auth.resource.pbac.NavigationRequirementRows.Requirement(action,requirement.group(),requirement.negated()));
                states.put(action,allowed.contains(action)?NavigationDependencyProjection.State.CONDITIONAL:NavigationDependencyProjection.State.NO_SOURCE);
            }
            if(!com.tiny.platform.infrastructure.auth.resource.pbac.NavigationRequirementRows.satisfied(requirements,states))throw new IllegalStateException("Navigation exceeds this role's reviewed capabilities");
        }
    }
    private String assignmentHash(long assignment) {
        var row=jdbc.queryForMap("SELECT a.id,a.principal_type,a.principal_id,a.role_id,a.tenant_id,a.scope_type,a.scope_id,a.status,CAST(a.start_time AS CHAR) starts_at,CAST(a.end_time AS CHAR) ends_at,r.generation FROM role_assignment a JOIN pbac_authorization_source_revision r ON r.source_kind='ASSIGNMENT' AND r.source_id=a.id WHERE a.id=? FOR UPDATE",assignment);
        return hash(mapper.writeValueAsString(new TreeMap<>(row)));
    }
    static Receipt decodeReceipt(UUID provisionId,String input,String document) {
        Receipt receipt=new tools.jackson.databind.ObjectMapper().readValue(document,Receipt.class);
        if(!KIND.equals(receipt.kind())||!provisionId.equals(receipt.commandId())||!input.equals(receipt.inputSha256())||receipt.entries().size()!=2
                ||receipt.entries().stream().map(Entry::subjectId).distinct().count()!=2||receipt.entries().stream().map(Entry::roleId).distinct().count()!=2
                ||receipt.entries().stream().map(Entry::assignmentId).distinct().count()!=2)
            throw new IllegalStateException("Not this maintenance protocol's original receipt");
        for(var entry:receipt.entries()) {
            if(entry.subjectId()<=0||entry.roleId()<=0||entry.assignmentId()<=0||entry.roleGeneration()<1||entry.assignmentSha256()==null
                    ||!entry.assignmentSha256().matches("[a-f0-9]{64}")||entry.roleCode()==null||entry.grants()==null||entry.grants().isEmpty()
                    ||entry.navigationKeys()==null||entry.navigationKeys().isEmpty()||entry.navigationRevision()==null||!entry.navigationRevision().matches("[1-9][0-9]*")
                    ||entry.grants().stream().map(GrantEntry::bindingId).distinct().count()!=entry.grants().size())throw new IllegalStateException("Incomplete original source proof");
            entry.navigationKeys().forEach(com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog::validateKey);
        }
        return receipt;
    }
    private void check(ReviewedWorkloadRegistration.TargetBinding target,String runtime,String version,LiveFence fence) {
        if(target==null||runtime==null||!runtime.matches("[a-f0-9]{64}")||fence==null
                ||!new LiveState(target,runtime,version).equals(fence.recheck())||!version.equals(registries.get().configurationVersion())
                ||target.operatorIdentity()==null||target.operatorIdentity().isBlank()||target.operatorIdentity().length()>100
                ||target.namespace()==null||target.namespace().isBlank()||target.deploymentUid()==null||target.deploymentUid().isBlank()
                ||target.writerFreezeSha256()==null||!target.writerFreezeSha256().matches("[a-f0-9]{64}")
                ||!("standard_cluster".equals(target.environment())||"owned-mysql".equals(target.environment())&&target.database().matches("tp_pbac_[a-f0-9]{32}")
                    ||"local-dev".equals(target.environment())&&fence instanceof LocalHumanGovernanceFence)
                ||!target.database().equals(jdbc.queryForObject("SELECT DATABASE()",String.class))||!target.serverUuid().equals(jdbc.queryForObject("SELECT @@server_uuid",String.class)))
            throw new IllegalStateException("Reviewed runtime/target/all-writer fence drift");
        var head=jdbc.queryForMap("SELECT h.epoch,r.digest FROM pbac_policy_head h JOIN pbac_policy_release r ON r.epoch=h.epoch WHERE h.id=1 FOR UPDATE");
        if(number(head,"epoch")!=target.headEpoch()||!target.headDigest().equals(head.get("digest")))throw new IllegalStateException("Policy head drift");
    }
    /** A dry run may precede the fixed start, but can never commit; apply never moves either boundary. */
    static void requireProvisionWindow(Instant startsAt,Instant endsAt,Instant now,boolean rollbackOnly) {
        if(startsAt==null||endsAt==null||now==null||!endsAt.isAfter(startsAt)||!now.isBefore(endsAt)
                ||!rollbackOnly&&now.isBefore(startsAt))throw new IllegalStateException("Fixed approved window not current");
    }
    private long insert(String sql,Object... values){var keys=new GeneratedKeyHolder();one(jdbc.update(c->{var statement=c.prepareStatement(sql,java.sql.Statement.RETURN_GENERATED_KEYS);for(int i=0;i<values.length;i++)statement.setObject(i+1,values[i]);return statement;},keys),"New source row");return Objects.requireNonNull(keys.getKey()).longValue();}
    private static Condition equal(Namespace namespace,String name,String value){return new Equal(new Attribute(namespace,name),new Text(value));}
    private LocalDateTime civil(Instant value){return LocalDateTime.ofInstant(value,zone);}
    private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private static void independent(){if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Independent maintenance transaction required");}
    private static void one(int count,String operation){if(count!=1)throw new IllegalStateException(operation+" affected unexpected rows");}
    private static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
}
