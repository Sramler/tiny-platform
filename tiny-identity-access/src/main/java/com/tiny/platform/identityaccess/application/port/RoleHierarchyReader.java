package com.tiny.platform.identityaccess.application.port;

import java.util.Collection;
import java.util.List;

/** Outbound role hierarchy port, independent of JPA entities and Spring Data. */
public interface RoleHierarchyReader {

    List<RoleHierarchyEdge> findParents(Long tenantId, Collection<Long> childRoleIds);

    List<RoleHierarchyEdge> findChildren(Long tenantId, Collection<Long> parentRoleIds);

    record RoleHierarchyEdge(Long childRoleId, Long parentRoleId) {
    }
}
