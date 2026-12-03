package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Node;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;
import com.tiny.platform.accesscontrol.infrastructure.jpa.navigation.JdbcRoleNavigationStore;
import com.tiny.platform.accesscontrol.adapter.web.api.RoleNavigationGrantUseCase;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.service.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.menu.runtime.MenuConfigVersionInvalidator;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;

/** Atomic role authorization editing; navigation and explicit business predicates share one transaction. */
@Service
public final class RoleNavigationGrants implements RoleNavigationGrantUseCase {
    private record Context(long actor,String scope,Long tenant) {}
    private final JdbcTemplate jdbc;
    private final JdbcRoleNavigationStore store;
    private final RoleQueries roles;
    private final RolePermissionQueries permissions;
    private final RolePermissionChanges changes;
    private final GrantConditionCommands conditions;
    private final TransactionTemplate transaction;
    private final MenuConfigVersionInvalidator versions;
    private final AuthorizationAuditService audit;
    private final ObjectMapper mapper;
    public RoleNavigationGrants(DataSource source,PlatformTransactionManager manager,RoleQueries roles,
            RolePermissionQueries permissions,RolePermissionChanges changes,GrantConditionCommands conditions,
            MenuConfigVersionInvalidator versions,AuthorizationAuditService audit,ObjectMapper mapper) {
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);store=new JdbcRoleNavigationStore(jdbc);
        this.roles=roles;this.permissions=permissions;this.changes=changes;this.conditions=conditions;
        this.versions=versions;this.audit=audit;this.mapper=mapper;
        transaction=new TransactionTemplate(manager);transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);transaction.setTimeout(30);
    }
    @Override public Snapshot read(long roleId) { return readStored(roleId); }
    @Override public Snapshot change(long roleId, Command command) { return changeStored(roleId, command); }
    private Snapshot response(long roleId,Context context,JdbcRoleNavigationStore.Snapshot stored,List<Long> visible) {
        return new Snapshot(stored.revision(),stored.catalogRevision(),stored.nodes(),stored.selectedKeys(),
            visible.stream().sorted().map(Object::toString).toList(),businessRevision(roleId,context),
            standalonePermissions(context,stored.nodes()).stream().map(Object::toString).toList());
    }
    private List<Long> standalonePermissions(Context context,List<Node> nodes) {
        var candidates=jdbc.queryForList("""
                SELECT p.id FROM permission p
                JOIN standalone_role_action c ON c.permission_id=p.id
                JOIN operation_definition o ON BINARY o.action=BINARY p.permission_code
                JOIN operation_configuration_head h ON h.id=1 AND h.enabled AND h.revision=o.revision
                JOIN operation_execution_binding e ON e.execution_point=c.execution_point
                    AND BINARY e.action=BINARY o.action AND e.revision=o.revision
                WHERE p.tenant_id <=> ? AND p.enabled ORDER BY p.id FOR SHARE
                """,Long.class,context.tenant());
        return excludePagePermissions(candidates,nodes);
    }
    static List<Long> excludePagePermissions(List<Long> candidates,List<Node> nodes) {
        var referenced=new HashSet<Long>();
        for(var node:nodes) {
            node.requirements().forEach(requirement->referenced.add(requirement.permissionId()));
            referenced.addAll(node.ownPermissionIds());
            referenced.addAll(node.independentPermissionIds());
        }
        return candidates.stream().filter(id->!referenced.contains(id)).toList();
    }
    private Snapshot readStored(long roleId) {
        var context=context(roleId);
        return transaction.execute(tx->{
            requireVisibleRole(roleId);
            var visible=permissions.visiblePermissionIds(roleId);
            return response(roleId,context,store.snapshot(roleId,context.scope(),context.tenant()),visible);
        });
    }
    private Snapshot changeStored(long roleId,Command command) {
        Objects.requireNonNull(command);var context=context(roleId);
        try { return transaction.execute(tx->{
            requireVisibleRole(roleId);
            ManagedGovernanceRoles.rejectOrdinaryMutation(jdbc,roleId);
            var before=store.snapshot(roleId,context.scope(),context.tenant());
            boolean businessChange=!command.businessConditions().isEmpty() || !command.removeBusinessPermissionIds().isEmpty();
            boolean replay=!jdbc.queryForList("SELECT command_id FROM role_navigation_receipt WHERE command_id=? FOR SHARE",String.class,command.commandId().toString()).isEmpty();
            if (!replay && (!before.revision().equals(command.expectedRevision())
                    || !before.catalogRevision().equals(command.catalogRevision()))) {
                throw new ConcurrentModificationException("Navigation authorization changed; reload before saving");
            }
            requireBusinessRevision(command,businessRevision(roleId,context),replay);
            // Check the entire navigation intent before writing any business grant. Both writes
            // join this transaction; stale revisions, denied parent chains or conditions roll back all.
            var catalog=new com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog(before.nodes());
            var selected=catalog.applyDelta(before.selectedKeys(),command.addKeys(),command.removeKeys());
            if(!command.businessConditions().isEmpty() || !command.removeBusinessPermissionIds().isEmpty()) {
                if(!replay){
                    requireExplicitBusinessIntent(before.nodes(),selected,command);
                    if(!command.explicitBusinessPermissionIds().isEmpty())
                        requireStandaloneSelections(command,standalonePermissions(context,before.nodes()));
                    verifySharedScopes(roleId,before.nodes(),selected,command);
                }
                var fixed=new HashMap<Long,String>();
                before.nodes().stream().filter(node->selected.contains(node.key())).flatMap(node->node.requirements().stream())
                    .filter(requirement->!requirement.negated() && requirement.fixedGrantCondition()!=null).forEach(requirement->{
                        var prior=fixed.putIfAbsent(requirement.permissionId(),requirement.fixedGrantCondition());
                        if(prior!=null && !com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(prior).equals(
                                com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(requirement.fixedGrantCondition())))
                            throw new IllegalArgumentException("Conflicting fixed prerequisite definitions");
                    });
                for(var addition:command.businessConditions())if(fixed.containsKey(addition.permissionId()) &&
                    !com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(fixed.get(addition.permissionId())).equals(
                        com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(addition.conditionDocument())))
                    throw new IllegalArgumentException("Fixed prerequisite condition must match the current resource definition");

                var childId=UUID.nameUUIDFromBytes((command.commandId()+":business-conditions").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                conditions.writeBatchInTransaction(roleId,new com.tiny.platform.identityaccess.application.dto.role.GrantConditionBatchCommand(childId,command.businessConditions(),command.removeBusinessPermissionIds()));
            }
            // This is an actual role-change PDP, not an empty permission mutation or a path exemption.
            var visible=new HashSet<>(permissions.visiblePermissionIds(roleId));
            var actual=new HashSet<>(jdbc.queryForList("SELECT permission_id FROM role_permission WHERE role_id=? AND normalized_tenant_id=? FOR SHARE",Long.class,roleId,context.tenant()==null?0:context.tenant()));
            var after=store.applyDelta(roleId,context.scope(),context.tenant(),command.expectedRevision(),command.catalogRevision(),
                command.addKeys(),command.removeKeys(),context.actor(),command.commandId(),businessChange?mapper.writeValueAsString(new TreeMap<>(Map.of("additions",command.businessConditions(),"removePermissionIds",command.removeBusinessPermissionIds(),"explicitBusinessPermissionIds",new TreeSet<>(command.explicitBusinessPermissionIds()),"expectedBusinessRevision",command.expectedBusinessRevision(),"sharedScopes",command.sharedScopes()))):"",prospective->{
                    // The store validates the complete resulting parent closure. Only additions
                    // are new grants; regranting every retained node blocks unrelated revocation.
                    for(Node node:prospective.nodes()) if(command.addKeys().contains(node.key()) && !before.selectedKeys().contains(node.key())) prove(roleId,node,visible,actual,false);
                    for(Node node:prospective.nodes()) if(prospective.selectedKeys().contains(node.key())
                        && node.requirements().stream().anyMatch(r->!r.negated() && command.removeBusinessPermissionIds().contains(r.permissionId())))
                        prove(roleId,node,visible,actual,false);
                    authorizeRemovals(roleId,before.nodes(),command.removeKeys(),actual);
                });
            boolean changed=!before.selectedKeys().equals(after.selectedKeys()) || !command.businessConditions().isEmpty() || !command.removeBusinessPermissionIds().isEmpty();
            if(changed) versions.bumpCurrentMenuConfigVersion("ROLE_NAVIGATION_GRANTS_CHANGED",context.actor());
            audit.logRolePermissionMutation(context.tenant(),roleId,"role.navigation.change",
                mapper.writeValueAsString(Map.of("commandId",command.commandId().toString(),"before",before.selectedKeys(),"after",after.selectedKeys(),"revision",after.revision(),"catalogRevision",after.catalogRevision())),!changed);
            return response(roleId,context,after,List.copyOf(visible));
        }); } catch(com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence.SourceRejected
                | com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence.SourceRejected rejected) {
            throw new AccessDeniedException("Current navigation authorization expired or was revoked; reload before saving",rejected);
        }
    }
    private void verifySharedScopes(long role,List<Node> nodes,Set<String> selected,Command command){
        for(var shared:command.sharedScopes()){
            var views=new HashMap<Long,GrantConditionCommands.View>();
            for(Long permission:shared.permissionIds())views.put(permission,conditions.read(role,permission));
            verifySharedScope(nodes,selected,command,shared,views);
        }
    }
    static void verifySharedScope(List<Node> nodes,Set<String> selected,Command command,RoleNavigationGrantUseCase.SharedScope shared,Map<Long,GrantConditionCommands.View> views){
        var node=nodes.stream().filter(n->n.key().equals(shared.nodeKey())&&selected.contains(n.key())).findFirst().orElseThrow(()->new IllegalArgumentException("Shared function must be selected"));
        var requirements=node.requirements().stream().filter(r->r.group()==shared.group()).toList();
        if(requirements.isEmpty() || requirements.stream().anyMatch(Requirement::negated))throw new IllegalArgumentException("Explicit positive function branch required");
        // Sharing one function range must not implicitly grant an independent API prerequisite.
        // The complete conjunction (including those prerequisites) is still checked by prove().
        var expected=requirements.stream().filter(r->r.fixedGrantCondition()==null&&node.ownPermissionIds().contains(r.permissionId())).map(Requirement::permissionId).collect(java.util.stream.Collectors.toSet());
        if(expected.isEmpty()||!expected.equals(shared.permissionIds()))throw new IllegalArgumentException("Shared range must cover exact non-fixed owner function branch");
        GrantConditionCommands.View first=null;String proposed=null,existing=null;
        for(Long permission:shared.permissionIds()){
            var view=Objects.requireNonNull(views.get(permission));
            if(view.grantLimitsRequired())throw new IllegalArgumentException("Governance ceilings require explicit independent configuration");
            if(first==null)first=view;
            if(view.resourceType()==null || !view.resourceType().equals(first.resourceType()) || !new HashSet<>(view.attributes()).equals(new HashSet<>(first.attributes())))throw new IllegalArgumentException("Function steps require different object ranges");
            var addition=command.businessConditions().stream().filter(a->a.permissionId()==permission).findFirst().orElseThrow(()->new IllegalArgumentException("Shared function step is missing"));
            if(!Objects.equals(addition.expectedRevision(),view.revision()))throw new IllegalArgumentException("Shared scope source revision changed");
            if(proposed!=null && !sameCondition(proposed,addition.conditionDocument()))throw new IllegalArgumentException("Shared function range differs between steps");
            proposed=addition.conditionDocument();
            if(view.revision()!=null && !"ABSENT".equals(view.revision()) && view.conditionDocument()!=null){
                if(existing!=null && !sameCondition(existing,view.conditionDocument()) && !shared.replaceDifferentConditions())throw new IllegalArgumentException("Independent existing ranges must not be merged");
                existing=view.conditionDocument();
            }
        }
    }
    private static boolean sameCondition(String left,String right){return com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(left).equals(com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.GrantSourceConditions.decode(right));}
    static void requireExplicitBusinessIntent(List<Node> nodes,Set<String> selected,Command command) {
        var referenced=new HashSet<Long>(command.explicitBusinessPermissionIds());
        var selectedRequirements=nodes.stream().filter(n->selected.contains(n.key())).flatMap(n->n.requirements().stream())
            .filter(r->!r.negated()).map(Requirement::permissionId).collect(java.util.stream.Collectors.toSet());
        referenced.addAll(selectedRequirements);
        if(command.businessConditions().stream().anyMatch(a->!referenced.contains(a.permissionId())))
            throw new IllegalArgumentException("Business conditions require selected navigation or an explicit business selection");
        var pageActions=nodes.stream().flatMap(n->n.ownPermissionIds().stream())
            .collect(java.util.stream.Collectors.toSet());
        if(command.businessConditions().stream().anyMatch(a->"ABSENT".equals(a.expectedRevision())
                && pageActions.contains(a.permissionId()) && !selectedRequirements.contains(a.permissionId())))
            throw new IllegalArgumentException("Select the page function before granting its business action");
    }
    static void requireBusinessRevision(Command command,String current,boolean replay) {
        if((!command.businessConditions().isEmpty() || !command.removeBusinessPermissionIds().isEmpty()) && command.expectedBusinessRevision()==null)
            throw new IllegalArgumentException("Current business revision required for business changes");
        if(!replay && command.expectedBusinessRevision()!=null && !command.expectedBusinessRevision().equals(current))
            throw new ConcurrentModificationException("Role business authorization changed; reload before saving");
    }
    static void requireStandaloneSelections(Command command,List<Long> standalone) {
        var eligible=Set.copyOf(standalone);
        if(command.businessConditions().stream().anyMatch(addition->"ABSENT".equals(addition.expectedRevision())
                && command.explicitBusinessPermissionIds().contains(addition.permissionId())
                && !eligible.contains(addition.permissionId())))
            throw new IllegalArgumentException("New standalone grant requires a reviewed action in the current scope");
    }
    private String businessRevision(long roleId,Context context) {
        // Exact target-role sources only. Locks are shared for reads; writes already hold the role
        // mutation lock. Include source generations so revoke/regrant cannot reuse an old draft.
        var rows=jdbc.queryForList("SELECT rp.id,rp.permission_id,c.revision,c.condition_document,"
            +"b.generation AS binding_generation,g.generation AS condition_generation,a.receipt_id,a.authorization_sha256 "
            +"FROM role_permission rp LEFT JOIN pbac_grant_condition c ON c.role_permission_id=rp.id "
            +"LEFT JOIN pbac_authorization_source_revision b ON b.source_kind='ROLE_PERMISSION' AND b.source_id=rp.id "
            +"LEFT JOIN pbac_authorization_source_revision g ON g.source_kind='CONDITION' AND g.source_id=rp.id "
            +"LEFT JOIN pbac_source_authorization a ON a.role_permission_id=rp.id "
            +"WHERE rp.role_id=? AND rp.normalized_tenant_id=? ORDER BY rp.permission_id,rp.id FOR SHARE",
            roleId,context.tenant()==null?0:context.tenant());
        try {
            String document=mapper.writeValueAsString(Map.of("roleId",roleId,"scope",context.scope(),"owner",context.tenant()==null?0:context.tenant(),"sources",rows));
            return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(document.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch(java.security.NoSuchAlgorithmException failure) {throw new IllegalStateException(failure);}
    }
    private void requireVisibleRole(long roleId) {
        if(roles.detail(roleId).isEmpty()) throw new AccessDeniedException("Managed role unavailable");
    }
    void authorizeRemovals(long roleId,List<Node> nodes,Set<String> removeKeys,Set<Long> actual) {
        // One current source fence per action; the delegated command still evaluates every
        // distinct permission. Repeating the complete fence for each carrier expires the
        // first proof before a whole directory branch can commit.
        var permissions=new TreeSet<Long>();
        for(var node:nodes) if(removeKeys.contains(node.key()) && !"DIRECTORY".equals(node.kind()))
            node.requirements().stream().filter(r->!r.negated() && actual.contains(r.permissionId()))
                .map(Requirement::permissionId).forEach(permissions::add);
        // Even a directory-only/no-op command requires the target role CHANGE decision.
        changes.authorizeNavigation(roleId,List.of(),List.copyOf(permissions));
    }
    void prove(long roleId,Node node,Set<Long> visible,Set<Long> actual,boolean removal) {
        // Directory carrier permission is structural only; legacy directory business requirements
        // must not silently grant or require unrelated tenant/business operations.
        if("DIRECTORY".equals(node.kind()) || node.accountBaseline()) return;
        if(removal) {
            // The outer command already authorizes the target role CHANGE. A business
            // revocation must not trap its now-unusable presentation selection forever.
            var remaining=node.requirements().stream().filter(r->!r.negated() && actual.contains(r.permissionId()))
                .map(Requirement::permissionId).distinct().sorted().toList();
            if(!remaining.isEmpty())changes.authorizeNavigation(roleId,List.of(),remaining);
            return;
        }
        if(!node.businessIssue().isEmpty())throw new AccessDeniedException(node.businessIssue());
        if(node.requirements().isEmpty()) throw new AccessDeniedException("Navigation carrier has no explicit business requirements");
        AccessDeniedException failure=null;
        for(List<Requirement> group:groups(node.requirements()).values()) {
            if(group.stream().anyMatch(r->r.negated()?actual.contains(r.permissionId()):!visible.contains(r.permissionId()))) continue;
            var positive=group.stream().filter(r->!r.negated()).map(Requirement::permissionId).distinct().sorted().toList();
            if(positive.isEmpty()) continue;
            try { conditions.verifyExistingNavigationGrants(roleId,positive); }
            catch(AccessDeniedException denied) { failure=denied;continue; }
            // A failed transactional role/delegation PDP terminates the command. Do not catch it
            // and try another alternative after the joined transaction has become rollback-only.
            changes.authorizeNavigation(roleId,positive,List.of());
            return;
        }
        throw new AccessDeniedException("Navigation requires a complete authorized business requirement group: "+node.key(),failure);
    }
    static Map<Integer,List<Requirement>> groups(List<Requirement> requirements) {
        var groups=new TreeMap<Integer,List<Requirement>>();
        for(var requirement:requirements) groups.computeIfAbsent(requirement.group(),ignored->new ArrayList<>()).add(requirement);
        return groups;
    }
    private static Context context(long roleId) {
        if(roleId<=0) throw new IllegalArgumentException("Positive role required");
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("Navigation command owns transaction");
        var auth=SecurityContextHolder.getContext().getAuthentication();var actor=CurrentActorResolver.resolveUserId(auth);
        if(auth==null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken || actor==null || actor<=0)
            throw new AccessDeniedException("Current subject required");
        Long tenant=TenantContext.getActiveTenantId();String scope=TenantContext.getActiveScopeType();
        boolean exact="PLATFORM".equals(scope)?tenant==null && TenantContext.getActiveScopeId()==null && CurrentActorResolver.resolveActiveTenantId(auth)==null:
            "TENANT".equals(scope) && tenant!=null && tenant>0 && tenant.equals(TenantContext.getActiveScopeId()) && tenant.equals(CurrentActorResolver.resolveActiveTenantId(auth));
        if(!exact) throw new AccessDeniedException("Exact current managed scope required");
        return new Context(actor,scope,tenant);
    }
}
