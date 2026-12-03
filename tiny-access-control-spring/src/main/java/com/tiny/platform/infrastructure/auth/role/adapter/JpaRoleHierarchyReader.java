package com.tiny.platform.infrastructure.auth.role.adapter;

import com.tiny.platform.identityaccess.application.port.RoleHierarchyReader;
import com.tiny.platform.infrastructure.auth.role.domain.RoleHierarchy;
import com.tiny.platform.infrastructure.auth.role.repository.RoleHierarchyRepository;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Repository;

@Repository
public class JpaRoleHierarchyReader implements RoleHierarchyReader {

    private final RoleHierarchyRepository repository;

    public JpaRoleHierarchyReader(RoleHierarchyRepository repository) {
        this.repository = repository;
    }

    @Override
    public List<RoleHierarchyEdge> findParents(Long tenantId, Collection<Long> childRoleIds) {
        List<RoleHierarchy> edges = tenantId == null
            ? repository.findByTenantIdIsNullAndChildRoleIdIn(childRoleIds)
            : repository.findByTenantIdAndChildRoleIdIn(tenantId, childRoleIds);
        return edges.stream().map(this::toEdge).toList();
    }

    @Override
    public List<RoleHierarchyEdge> findChildren(Long tenantId, Collection<Long> parentRoleIds) {
        List<RoleHierarchy> edges = tenantId == null
            ? repository.findByTenantIdIsNullAndParentRoleIdIn(parentRoleIds)
            : repository.findByTenantIdAndParentRoleIdIn(tenantId, parentRoleIds);
        return edges.stream().map(this::toEdge).toList();
    }

    private RoleHierarchyEdge toEdge(RoleHierarchy edge) {
        return new RoleHierarchyEdge(edge.getChildRoleId(), edge.getParentRoleId());
    }
}
