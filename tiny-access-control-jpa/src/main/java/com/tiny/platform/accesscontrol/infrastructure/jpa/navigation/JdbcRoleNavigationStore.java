package com.tiny.platform.accesscontrol.infrastructure.jpa.navigation;

import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Node;
import com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog.Requirement;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract.WorkloadDependency;
import com.tiny.platform.accesscontrol.domain.pbac.OperationContracts;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.sql.Connection;
import java.util.*;
import java.util.function.Consumer;

/** Persistence only. Callers must perform PBAC and audit within this same transaction. */
public final class JdbcRoleNavigationStore {
    private final JdbcTemplate jdbc;
    public JdbcRoleNavigationStore(JdbcTemplate jdbc) { this.jdbc=Objects.requireNonNull(jdbc); }
    public record Snapshot(String revision,String catalogRevision,List<Node> nodes,Set<String> selectedKeys) {
        public Snapshot { nodes=List.copyOf(nodes);selectedKeys=Set.copyOf(selectedKeys); }
    }
    public RoleNavigationCatalog catalog(String scopeType,Long tenantId) {
        requireTransaction();scope(scopeType,tenantId);
        var nodes=new ArrayList<Node>();
        var menuRequirements=requirements("menu_permission_requirement","menu_id",tenantId);
        var actionRequirements=requirements("ui_action_permission_requirement","ui_action_id",tenantId);
        jdbc.query("SELECT id,parent_id,title,type,path,enabled FROM menu WHERE tenant_id <=> ? AND BINARY resource_level=BINARY ? ORDER BY id LIMIT 10001 FOR SHARE",rs->{
            long id=rs.getLong("id");Long parent=rs.getObject("parent_id",Long.class);
            nodes.add(new Node("MENU:"+id,parent==null || parent==0?null:"MENU:"+parent,rs.getString("title"),rs.getInt("type")==0?"DIRECTORY":"MENU",rs.getString("path"),"",rs.getBoolean("enabled"),menuRequirements.getOrDefault(id,List.of())));
        },tenantId,scopeType);
        jdbc.query("SELECT id,parent_menu_id,parent_ui_action_id,presentation_kind,title,page_path,action_key,enabled FROM ui_action WHERE tenant_id <=> ? AND BINARY resource_level=BINARY ? AND parent_menu_id IS NOT NULL ORDER BY id LIMIT 10001 FOR SHARE",rs->{
            long id=rs.getLong("id");Long parent=rs.getObject("parent_menu_id",Long.class);
            if(nodes.stream().noneMatch(n->n.key().equals("MENU:"+parent)))return;
            Long actionParent=rs.getObject("parent_ui_action_id",Long.class);
            nodes.add(new Node("UI_ACTION:"+id,actionParent==null?"MENU:"+parent:"UI_ACTION:"+actionParent,rs.getString("title"),rs.getString("presentation_kind"),rs.getString("page_path"),rs.getString("action_key"),rs.getBoolean("enabled"),actionRequirements.getOrDefault(id,List.of())));
        },tenantId,scopeType);
        var actionOwners=new HashMap<Long,Long>();
        jdbc.query("SELECT id,parent_menu_id FROM ui_action WHERE tenant_id <=> ? AND BINARY resource_level=BINARY ? ORDER BY id LIMIT 10001 FOR SHARE",rs->{actionOwners.put(rs.getLong(1),rs.getObject(2,Long.class));},tenantId,scopeType);
        for(var node:nodes)if(node.key().startsWith("UI_ACTION:") && node.parentKey().startsWith("UI_ACTION:")) {
            Long owner=actionOwners.get(Long.parseLong(node.key().substring(10)));
            Long parentOwner=actionOwners.get(Long.parseLong(node.parentKey().substring(10)));
            if(owner==null || !owner.equals(parentOwner))throw new IllegalArgumentException("Cross-page UI action parent");
        }
        var closure=new JdbcNavigationBusinessRequirements(jdbc);
        var resolved=new HashMap<String,JdbcNavigationBusinessRequirements.Resolved>();
        for(String kind:List.of("MENU","UI_ACTION")) {
            var own=new HashMap<Long,List<Requirement>>();
            for(var node:nodes)if(node.key().startsWith(kind+":")&&!node.kind().equals("DIRECTORY")&&!node.accountBaseline())own.put(Long.parseLong(node.key().substring(kind.length()+1)),node.requirements());
            closure.read(kind,own.keySet(),scopeType,tenantId,own).forEach((id,value)->resolved.put(kind+":"+id,value));
        }
        return new RoleNavigationCatalog(nodes.stream().map(node->{
            var dependency=resolved.get(node.key());
            if(dependency==null)return node;
            List<WorkloadDependency> workloads=node.enabled()?dependency.currentExecutionPoints().stream()
                .flatMap(point->OperationContracts.workloadDependencies(point).stream()).toList():List.of();
            return new Node(node.key(),node.parentKey(),node.title(),node.kind(),node.path(),node.actionKey(),node.enabled(),dependency.requirements(),
                node.accountBaseline(),dependency.issue(),dependency.revision(),dependency.ownPermissionIds(),dependency.independentPermissionIds(),workloads);
        }).toList());
    }
    public Snapshot snapshot(long roleId,String scopeType,Long tenantId) {
        requireTransaction();lockRole(roleId,scopeType,tenantId,false);
        var catalog=catalog(scopeType,tenantId);
        var revisions=jdbc.queryForList("SELECT revision FROM role_navigation_revision WHERE role_id=? FOR SHARE",Long.class,roleId);
        return new Snapshot(revisions.isEmpty()?"0":Long.toString(revisions.getFirst()),catalog.revision(),catalog.nodes(),selected(roleId));
    }
    public Snapshot applyDelta(long roleId,String scopeType,Long tenantId,String expectedRevision,String expectedCatalogRevision,Set<String> addKeys,Set<String> removeKeys,long actorId) {
        return applyDelta(roleId,scopeType,tenantId,expectedRevision,expectedCatalogRevision,addKeys,removeKeys,actorId,ignored->{});
    }
    public Snapshot applyDelta(long roleId,String scopeType,Long tenantId,String expectedRevision,String expectedCatalogRevision,Set<String> addKeys,Set<String> removeKeys,long actorId,Consumer<Snapshot> validator) {
        requireTransaction();if(actorId<=0) throw new IllegalArgumentException("Actor required");
        lockRole(roleId,scopeType,tenantId);
        var catalog=catalog(scopeType,tenantId);
        var revisions=jdbc.queryForList("SELECT revision FROM role_navigation_revision WHERE role_id=? FOR UPDATE",Long.class,roleId);
        long revision=revisions.isEmpty()?0:revisions.getFirst();
        if(!Long.toString(revision).equals(expectedRevision) || !catalog.revision().equals(expectedCatalogRevision)) throw new ConcurrentModificationException("Navigation authorization changed; reload before saving");
        var before=selected(roleId);var after=catalog.applyDelta(before,Set.copyOf(addKeys),Set.copyOf(removeKeys));
        long next=before.equals(after)?revision:Math.addExact(revision,1);
        var result=new Snapshot(Long.toString(next),catalog.revision(),catalog.nodes(),after);
        Objects.requireNonNull(validator).accept(result);
        if(next==revision)return result;
        for(String key:new TreeSet<>(removeKeys)) {var parts=key.split(":");jdbc.update("DELETE FROM role_navigation_grant WHERE role_id=? AND carrier_type=? AND carrier_id=?",roleId,parts[0],Long.parseLong(parts[1]));}
        for(String key:new TreeSet<>(addKeys)) if(!before.contains(key)) {var parts=key.split(":");jdbc.update("INSERT INTO role_navigation_grant(role_id,carrier_type,carrier_id,created_at,created_by) VALUES(?,?,?,CURRENT_TIMESTAMP(6),?)",roleId,parts[0],Long.parseLong(parts[1]),actorId);}
        if(revisions.isEmpty()) jdbc.update("INSERT INTO role_navigation_revision(role_id,revision) VALUES(?,?)",roleId,next);
        else jdbc.update("UPDATE role_navigation_revision SET revision=? WHERE role_id=?",next,roleId);
        return result;
    }
    public Snapshot applyDelta(long roleId,String scopeType,Long tenantId,String expectedRevision,String expectedCatalogRevision,Set<String> addKeys,Set<String> removeKeys,long actorId,UUID commandId,Consumer<Snapshot> validator) {
        return applyDelta(roleId,scopeType,tenantId,expectedRevision,expectedCatalogRevision,addKeys,removeKeys,actorId,commandId,"",validator);
    }
    public Snapshot applyDelta(long roleId,String scopeType,Long tenantId,String expectedRevision,String expectedCatalogRevision,Set<String> addKeys,Set<String> removeKeys,long actorId,UUID commandId,String composedIntent,Consumer<Snapshot> validator) {
        requireTransaction();Objects.requireNonNull(commandId);Objects.requireNonNull(composedIntent);lockRole(roleId,scopeType,tenantId);
        String payload=roleId+"|"+actorId+"|"+scopeType+"|"+tenantId+"|"+expectedRevision+"|"+expectedCatalogRevision+"|"+new TreeSet<>(addKeys)+"|"+new TreeSet<>(removeKeys);
        if(!composedIntent.isEmpty()) payload+="|business:"+composedIntent;
        String hash;
        try {hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException ex){throw new IllegalStateException(ex);}
        var receipts=jdbc.queryForList("SELECT payload_hash,result_revision FROM role_navigation_receipt WHERE command_id=? FOR UPDATE",commandId.toString());
        if(!receipts.isEmpty()) {
            var receipt=receipts.getFirst();
            if(!hash.equals(receipt.get("payload_hash")))throw new ConcurrentModificationException("Command ID already used for another navigation delta");
            var current=snapshot(roleId,scopeType,tenantId);
            if(!current.revision().equals(receipt.get("result_revision").toString()) || !current.catalogRevision().equals(expectedCatalogRevision))throw new ConcurrentModificationException("Navigation receipt no longer current");
            validator.accept(current);return current;
        }
        var result=applyDelta(roleId,scopeType,tenantId,expectedRevision,expectedCatalogRevision,addKeys,removeKeys,actorId,validator);
        jdbc.update("INSERT INTO role_navigation_receipt(command_id,role_id,actor_id,scope_owner_id,payload_hash,result_revision,created_at) VALUES(?,?,?,?,?,?,CURRENT_TIMESTAMP(6))",commandId.toString(),roleId,actorId,tenantId,hash,Long.parseLong(result.revision()));
        return result;
    }
    /** Caller supplies current, fenced effective role IDs (including validated inheritance). */
    public Set<String> selectedForRoles(Collection<Long> roleIds,String scopeType,Long tenantId) {
        requireTransaction();scope(scopeType,tenantId);
        if(roleIds.size()>10000)throw new IllegalArgumentException("Role budget exceeded");
        var keys=new TreeSet<String>();
        for(Long roleId:new TreeSet<>(roleIds)) {
            if(roleId==null || roleId<=0)throw new IllegalArgumentException("Invalid role");
            var present=jdbc.queryForList("SELECT id FROM role WHERE id=? AND tenant_id <=> ? AND BINARY role_level=BINARY ? AND enabled=1 FOR SHARE",Long.class,roleId,tenantId,scopeType);
            if(!present.isEmpty())keys.addAll(selected(roleId));
        }
        return Collections.unmodifiableSet(keys);
    }
    private Set<String> selected(long roleId) {
        var keys=new TreeSet<String>();
        jdbc.query("SELECT carrier_type,carrier_id FROM role_navigation_grant WHERE role_id=? ORDER BY carrier_type,carrier_id LIMIT 10001 FOR SHARE",rs->{keys.add(rs.getString(1)+":"+rs.getLong(2));},roleId);
        if(keys.size()>10000)throw new IllegalArgumentException("Selection budget exceeded");
        return keys;
    }
    private Map<Long,List<Requirement>> requirements(String table,String owner,Long tenantId) {
        var result=new HashMap<Long,List<Requirement>>();
        jdbc.query("SELECT "+owner+",requirement_group,permission_id,negated,"+("menu_permission_requirement".equals(table)?"fixed_grant_condition":"NULL")+" AS fixed_grant_condition FROM "+table+" WHERE tenant_id <=> ? ORDER BY "+owner+",requirement_group,sort_order,id LIMIT 100001 FOR SHARE",rs->{result.computeIfAbsent(rs.getLong(1),ignored->new ArrayList<>()).add(new Requirement(rs.getInt(2),rs.getLong(3),rs.getBoolean(4),rs.getString(5)));},tenantId);
        if(result.values().stream().mapToInt(List::size).sum()>100000)throw new IllegalArgumentException("Requirement budget exceeded");
        return result;
    }
    private void lockRole(long roleId,String scopeType,Long tenantId) {
        lockRole(roleId,scopeType,tenantId,true);
    }
    private void lockRole(long roleId,String scopeType,Long tenantId,boolean mutation) {
        scope(scopeType,tenantId);
        if(roleId<=0 || jdbc.queryForList("SELECT id FROM role WHERE id=? AND tenant_id <=> ? AND BINARY role_level=BINARY ? "+(mutation?"FOR UPDATE":"FOR SHARE"),Long.class,roleId,tenantId,scopeType).size()!=1)throw new IllegalArgumentException("Role unavailable in current scope");
    }
    private static void scope(String type,Long tenant) {
        if(!("PLATFORM".equals(type)&&tenant==null || "TENANT".equals(type)&&tenant!=null&&tenant>0))throw new IllegalArgumentException("Invalid navigation scope");
    }
    private static void requireTransaction() {
        if(!TransactionSynchronizationManager.isActualTransactionActive() || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),Connection.TRANSACTION_REPEATABLE_READ))
            throw new IllegalStateException("Writable repeatable-read transaction required");
    }
}
