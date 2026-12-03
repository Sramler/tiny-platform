package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.infrastructure.auth.role.domain.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Current constraint facts for an explicit role closure, never the whole owner catalogue. */
@Component
public final class JdbcRoleConstraintSnapshotReader {
    public record Snapshot(List<RoleHierarchy> hierarchy,List<RoleMutex> mutex,List<RolePrerequisite> prerequisites,List<RoleCardinality> cardinality) {
        public Snapshot { hierarchy=List.copyOf(hierarchy);mutex=List.copyOf(mutex);prerequisites=List.copyOf(prerequisites);cardinality=List.copyOf(cardinality); }
    }
    private final JdbcTemplate jdbc;
    public JdbcRoleConstraintSnapshotReader(DataSource source){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);}
    public Snapshot read(Long tenant,Collection<Long> roots) {return read(tenant,roots,false);}
    /** Constraint commands lock their two endpoint roots exclusively in the same sorted closure order. */
    public Snapshot readForMutation(Long tenant,Collection<Long> roots) {return read(tenant,roots,true);}
    private Snapshot read(Long tenant,Collection<Long> roots,boolean mutation) {
        if(!TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("Constraint snapshot requires the mutation transaction");
        if(tenant!=null&&tenant<=0 || roots==null || roots.isEmpty() || roots.stream().anyMatch(id->id==null||id<=0))throw new IllegalArgumentException("Exact owner and role roots required");
        var direct=new TreeSet<>(roots);var planned=new TreeSet<Long>();var pending=new ArrayDeque<>(direct);int edges=0;
        while(!pending.isEmpty()){
            long role=pending.removeFirst();if(!planned.add(role))continue;
            if(planned.size()>10000)throw new IllegalStateException("Role constraint closure exceeds budget");
            var parents=hierarchy(tenant,role,false);edges+=parents.size();if(edges>10000)throw new IllegalStateException("Role constraint closure exceeds budget");
            parents.forEach(edge->pending.add(edge.getParentRoleId()));
        }
        // Discovery conveys no authority. Lock the complete planned role set before current
        // edge ranges; a concurrently introduced parent outside it rejects this transaction.
        for(long role:planned){
            var held=jdbc.queryForList("SELECT id,description FROM role WHERE id=? AND tenant_id <=> ? AND BINARY role_level=BINARY ? "+(mutation&&direct.contains(role)?"FOR UPDATE":"FOR SHARE"),role,tenant,tenant==null?"PLATFORM":"TENANT");
            if(held.size()!=1)throw changed();
        }
        var hierarchy=new ArrayList<RoleHierarchy>();
        for(long role:planned){var current=hierarchy(tenant,role,true);if(current.stream().anyMatch(edge->!planned.contains(edge.getParentRoleId())))throw changed();hierarchy.addAll(current);if(hierarchy.size()>10000)throw new IllegalStateException("Role constraint closure exceeds budget");}
        var mutex=new ArrayList<RoleMutex>();var prerequisites=new ArrayList<RolePrerequisite>();var cardinality=new ArrayList<RoleCardinality>();
        String in=String.join(",",Collections.nCopies(planned.size(),"?"));
        for(long role:planned){
            var arguments=new ArrayList<Object>();arguments.add(tenant);arguments.add(role);arguments.addAll(planned);
            mutex.addAll(rows("SELECT left_role_id,right_role_id FROM role_mutex WHERE tenant_id <=> ? AND left_role_id=? AND right_role_id IN ("+in+") ORDER BY right_role_id LIMIT 10001 FOR SHARE",(rs,index)->{var row=new RoleMutex();row.setTenantId(tenant);row.setLeftRoleId(rs.getLong("left_role_id"));row.setRightRoleId(rs.getLong("right_role_id"));return row;},arguments.toArray()));
            cardinality.addAll(rows("SELECT role_id,scope_type,max_assignments FROM role_cardinality WHERE tenant_id <=> ? AND role_id=? ORDER BY scope_type LIMIT 10001 FOR SHARE",(rs,index)->{var row=new RoleCardinality();row.setTenantId(tenant);row.setRoleId(rs.getLong("role_id"));row.setScopeType(rs.getString("scope_type"));row.setMaxAssignments((Integer)rs.getObject("max_assignments"));return row;},tenant,role));
            if(mutex.size()+cardinality.size()>10000)throw new IllegalStateException("Applicable role constraint set exceeds budget");
        }
        for(long role:direct){
            prerequisites.addAll(rows("SELECT role_id,required_role_id FROM role_prerequisite WHERE tenant_id <=> ? AND role_id=? ORDER BY required_role_id LIMIT 10001 FOR SHARE",(rs,index)->{var row=new RolePrerequisite();row.setTenantId(tenant);row.setRoleId(rs.getLong("role_id"));row.setRequiredRoleId(rs.getLong("required_role_id"));return row;},tenant,role));
            if(prerequisites.size()+mutex.size()+cardinality.size()>10000)throw new IllegalStateException("Applicable role constraint set exceeds budget");
        }
        return new Snapshot(hierarchy,mutex,prerequisites,cardinality);
    }
    private List<RoleHierarchy> hierarchy(Long tenant,long role,boolean lock){
        return rows("SELECT child_role_id,parent_role_id FROM role_hierarchy WHERE tenant_id <=> ? AND child_role_id=? ORDER BY parent_role_id LIMIT 10001"+(lock?" FOR SHARE":""),(rs,index)->{var row=new RoleHierarchy();row.setTenantId(tenant);row.setChildRoleId(rs.getLong("child_role_id"));row.setParentRoleId(rs.getLong("parent_role_id"));return row;},tenant,role);
    }
    private <T>List<T> rows(String sql,RowMapper<T> mapper,Object...arguments){var rows=jdbc.query(sql,mapper,arguments);if(rows.size()>10000)throw new IllegalStateException("Applicable role constraint set exceeds budget");return rows;}
    private static org.springframework.web.server.ResponseStatusException changed(){return new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"Role constraint closure changed; retry the complete transaction");}
}
