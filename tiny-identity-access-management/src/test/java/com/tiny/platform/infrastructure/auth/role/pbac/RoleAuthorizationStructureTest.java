package com.tiny.platform.infrastructure.auth.role.pbac;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RoleAuthorizationStructureTest {
    @Test void compositionRetainsEveryExistingUseCaseExactlyOnce() {
        var names=Arrays.stream(RoleAuthorizationConfiguration.class.getDeclaredMethods())
            .filter(m->m.isAnnotationPresent(Bean.class)).map(java.lang.reflect.Method::getName).toList();
        assertEquals(11,names.size());
        assertEquals(Set.of("roleQueries","rolePermissionChanges","rolePermissionQueries","roleDefinitions",
            "roleMemberQueries","roleMemberChanges","userRoleAssignments","grantConditionCommands",
            "platformRoleChanges","platformRoleLookupService","platformRoleApprovalExecution"),new HashSet<>(names));
    }
    @Test void obsoleteConfigurationAndUnusedAuthenticationHelperCannotReturnAsBytecode() {
        for(String name:List.of("RoleInitialNavigation","WorkflowAccessOperationsConfiguration","NavigationGrantAuthenticationCondition",
            "RoleReadPbacConfiguration","RoleMemberPbacConfiguration","UserRolePbacConfiguration",
            "GrantConditionPbacConfiguration","PlatformRoleApprovalPbacConfiguration"))
            assertThrows(ClassNotFoundException.class,()->Class.forName(getClass().getPackageName()+"."+name));
    }
    @Test void revokeBindsBothRelationshipEndpointsAndRejectsConcurrentDisappearance() {
        var jdbc=mock(JdbcTemplate.class);
        assertThrows(AccessDeniedException.class,()->TenantRoleAssignments.revoke(jdbc,7,9,42,99));
        verify(jdbc).update(contains("role_id=? AND principal_id=?"),eq(99L),eq(7L),eq(9L),eq(42L),eq(7L));
        when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
        assertDoesNotThrow(()->TenantRoleAssignments.revoke(jdbc,7,9,42,99));
    }
}
