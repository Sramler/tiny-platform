package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.identityaccess.application.service.RoleConstraintService;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tiny.platform.infrastructure.auth.role.domain.Role;
import com.tiny.platform.infrastructure.auth.role.domain.RoleHierarchy;
import com.tiny.platform.infrastructure.auth.role.domain.RoleMutex;
import com.tiny.platform.infrastructure.auth.role.domain.RolePrerequisite;
import com.tiny.platform.infrastructure.auth.role.domain.RoleCardinality;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleCardinalityRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleHierarchyRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleMutexRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RolePrerequisiteRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(MockitoExtension.class)
class RoleConstraintServiceImplTest {

    @Mock
    private RoleHierarchyRepository roleHierarchyRepository;

    @Mock
    private RoleMutexRepository roleMutexRepository;

    @Mock
    private RoleConstraintViolationLogWriteService violationLogWriteService;

    @Mock
    private RolePrerequisiteRepository rolePrerequisiteRepository;

    @Mock
    private RoleCardinalityRepository roleCardinalityRepository;

    @Mock
    private RoleAssignmentRepository roleAssignmentRepository;

    @Mock
    private RoleRepository roleRepository;

    @Mock
    private JdbcRoleConstraintSnapshotReader currentConstraints;

    @InjectMocks
    private RoleConstraintServiceImpl service;

    private static Role platformRole(long id) {
        Role r = new Role();
        r.setId(id);
        r.setTenantId(null);
        r.setRoleLevel("PLATFORM");
        return r;
    }

    private final LocalDateTime observed = LocalDateTime.of(2026, 10, 11, 0, 0);
    private void roles(long... ids) {
        for (long id : ids) { var role = new Role(); role.setId(id); role.setTenantId(1L); role.setRoleLevel("TENANT");
            when(roleRepository.findById(id)).thenReturn(java.util.Optional.of(role)); }
    }
    @Test void mutexAlwaysRejectsAndRecordsViolation() {
        roles(10L,20L); var mutex = new RoleMutex(); mutex.setLeftRoleId(10L); mutex.setRightRoleId(20L);
        when(currentConstraints.read(eq(1L),anyCollection())).thenReturn(new JdbcRoleConstraintSnapshotReader.Snapshot(List.of(),List.of(mutex),List.of(),List.of()));
        assertThatThrownBy(()->service.validateCurrentAssignments("USER",1L,1L,"TENANT",1L,List.of(10L,20L),observed))
            .isInstanceOf(BusinessException.class).hasMessageContaining("互斥角色冲突");
        verify(violationLogWriteService).write(argThat(log -> "MUTEX".equals(log.getViolationType())));
    }
    @Test void prerequisiteAlwaysRejects() {
        roles(10L); var rule = new RolePrerequisite(); rule.setRoleId(10L); rule.setRequiredRoleId(20L);
        when(currentConstraints.read(eq(1L),anyCollection())).thenReturn(new JdbcRoleConstraintSnapshotReader.Snapshot(List.of(),List.of(),List.of(rule),List.of()));
        assertThatThrownBy(()->service.validateCurrentAssignments("USER",1L,1L,"TENANT",1L,List.of(10L),observed))
            .isInstanceOf(BusinessException.class);
    }
    @Test void retiredScopesAndIncompleteFactsRejectBeforeReadingConstraints() {
        for(String scope:List.of("ORG","DEPT")) assertThatThrownBy(()->service.validateCurrentAssignments("USER",1L,1L,scope,1L,List.of(10L),observed)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->service.validateCurrentAssignments("USER",1L,1L,"TENANT",2L,List.of(10L),observed)).isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(currentConstraints);
    }
    @Test void hierarchyCycleRejectsBeforeAssignment() {
        var a=new RoleHierarchy(); a.setChildRoleId(10L); a.setParentRoleId(20L);
        var b=new RoleHierarchy(); b.setChildRoleId(20L); b.setParentRoleId(10L);
        when(currentConstraints.read(eq(1L),anyCollection())).thenReturn(new JdbcRoleConstraintSnapshotReader.Snapshot(List.of(a,b),List.of(),List.of(),List.of()));
        assertThatThrownBy(()->service.validateCurrentAssignments("USER",1L,1L,"TENANT",1L,List.of(10L),observed)).isInstanceOf(IllegalStateException.class).hasMessageContaining("cycle");
    }
    @Test void cardinalityUsesCurrentLockedRowsAndAlwaysRejects() {
        roles(10L); var rule=new RoleCardinality(); rule.setRoleId(10L); rule.setScopeType("TENANT"); rule.setMaxAssignments(1);
        when(currentConstraints.read(eq(1L),anyCollection())).thenReturn(new JdbcRoleConstraintSnapshotReader.Snapshot(List.of(),List.of(),List.of(),List.of(rule)));
        when(roleAssignmentRepository.findCurrentUserRoleIdsInExactScopeForUpdate(1L,1L,"TENANT",1L,observed.toString())).thenReturn(List.of());
        when(roleAssignmentRepository.findCurrentRoleUserIdsInExactScopeForUpdate(10L,1L,"TENANT",1L,observed.toString())).thenReturn(List.of(2L));
        assertThatThrownBy(()->service.validateCurrentAssignments("USER",1L,1L,"TENANT",1L,List.of(10L),observed)).isInstanceOf(BusinessException.class);
    }
}
