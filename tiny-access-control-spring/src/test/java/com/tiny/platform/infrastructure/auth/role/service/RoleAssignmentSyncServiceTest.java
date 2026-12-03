package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.identityaccess.application.service.RoleConstraintService;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.infrastructure.auth.org.domain.OrganizationUnit;
import com.tiny.platform.infrastructure.auth.org.repository.OrganizationUnitRepository;
import com.tiny.platform.infrastructure.auth.org.repository.UserUnitRepository;
import com.tiny.platform.infrastructure.auth.role.domain.RoleAssignment;
import com.tiny.platform.infrastructure.auth.role.repository.RoleAssignmentRepository;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import com.tiny.platform.infrastructure.auth.user.domain.TenantUser;
import com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository;
import com.tiny.platform.infrastructure.auth.user.repository.UserRepository;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("nullness")
class RoleAssignmentSyncServiceTest {
    @Test
    void finiteGovernanceSourceCannotBeRemovedReaddedOrAssignedToAnotherActor() {
        var assignments=mock(RoleAssignmentRepository.class);
        when(assignments.findGovernanceProvisionForRoleCurrent("42")).thenReturn(List.of("immutable-provision"));
        var service=new RoleAssignmentSyncService(mock(TenantUserRepository.class),assignments,
            mock(RoleConstraintService.class),mock(AuthorizationAuditService.class),userRepository());
        var now=java.time.LocalDateTime.now();
        var grant=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(42L),List.of());
        var revoke=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(),List.of(42L));
        for(var delta:List.of(grant,revoke)) {
            assertThatThrownBy(()->service.applyUserPlatformRoleChanges(5L,delta,now))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
            assertThatThrownBy(()->service.precheckUserPlatformRoleChanges(5L,delta,now))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        }
        for(String action:List.of("GRANT","REVOKE")) {
            assertThatThrownBy(()->service.applyUserPlatformRoleChange(5L,42L,action))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        }
        verify(assignments,never()).deleteUserPlatformRole(any(),any());
        verify(assignments,never()).saveAll(any());
    }



    @Test
    void existing_active_membership_is_not_rewritten_by_provisioning() {
        var memberships = mock(TenantUserRepository.class);
        var service = new RoleAssignmentSyncService(memberships,
                mock(RoleAssignmentRepository.class),
                mock(RoleConstraintService.class),
                mock(AuthorizationAuditService.class),
                userRepository());
        when(memberships.findCurrentMembershipStateForUpdate(1L, 5L)).thenReturn(Optional.of("ACTIVE"));
        service.ensureTenantMembership(5L, 1L, true);
        verify(memberships, never()).save(any());
        verify(memberships).findCurrentMembershipStateForUpdate(1L, 5L);
    }

    private static UserRepository userRepository() {
        var users = mock(UserRepository.class);
        when(users.lockIdentityForRoleMutation(any())).thenAnswer(inv -> Optional.of(inv.getArgument(0)));
        return users;
    }

    @Test void approvedFiniteGrantSavesOnlyItsOriginalEndTimeAndDoesNotRenewExistingAssignments() {
        var assignments=mock(RoleAssignmentRepository.class);
        var service=new RoleAssignmentSyncService(mock(TenantUserRepository.class),assignments,
            mock(RoleConstraintService.class),mock(AuthorizationAuditService.class),userRepository());
        var now=java.time.Instant.parse("2026-11-10T00:00:00Z");
        service.useClock(java.time.Clock.fixed(now,java.time.ZoneOffset.UTC));
        var end=java.time.LocalDateTime.ofInstant(now.plusSeconds(1800),java.time.ZoneOffset.UTC);
        service.applyUserPlatformRoleChange(5L,42L,"GRANT",end);
        @SuppressWarnings("unchecked") var captured=(ArgumentCaptor<List<RoleAssignment>>)(ArgumentCaptor<?>)ArgumentCaptor.forClass(List.class);
        verify(assignments).saveAll(captured.capture());
        assertThat(captured.getValue()).hasSize(1);
        assertThat(captured.getValue().getFirst().getEndTime()).isEqualTo(end);
        assertThat(captured.getValue().getFirst().getStartTime()).isEqualTo(java.time.LocalDateTime.ofInstant(now,java.time.ZoneOffset.UTC));
        when(assignments.findCurrentPlatformRoleIdsForUpdate(eq(5L),any())).thenReturn(List.of(42L));
        when(assignments.findAllPlatformRoleIdsForUpdate(5L)).thenReturn(List.of(42L));
        assertThatThrownBy(()->service.applyUserPlatformRoleChange(5L,42L,"GRANT",end.plusMinutes(1)))
            .isInstanceOf(BusinessException.class).hasMessageContaining("不能通过审批续期");
        verify(assignments,times(1)).saveAll(any());
    }

    @Test void legacyRoleOnlyRevocationStillRejectsNonCurrentSources() {
        var assignments=mock(RoleAssignmentRepository.class);
        var service=new RoleAssignmentSyncService(mock(TenantUserRepository.class),assignments,mock(RoleConstraintService.class),mock(AuthorizationAuditService.class),userRepository());
        when(assignments.findAllPlatformRoleIdsForUpdate(5L)).thenReturn(List.of(42L));
        when(assignments.findCurrentPlatformRoleIdsForUpdate(eq(5L),any())).thenReturn(List.of());
        assertThatThrownBy(()->service.applyUserPlatformRoleChange(5L,42L,"REVOKE")).isInstanceOf(BusinessException.class).hasMessageContaining("非当前分配");
        verify(assignments,never()).deleteUserPlatformRole(any(),any());verify(assignments,never()).deleteExactPlatformSource(any(),any(),any());
    }

    @Test void exactRevocationAllowsExpiredFutureAndInactiveSourcesWithoutGrantEffects() {
        var now=java.time.Instant.parse("2026-11-10T00:00:00Z");
        var wall=java.time.LocalDateTime.ofInstant(now,java.time.ZoneOffset.UTC);
        for(int kind=0;kind<3;kind++) {
            var assignments=mock(RoleAssignmentRepository.class);var constraints=mock(RoleConstraintService.class);
            var audit=mock(AuthorizationAuditService.class);
            var service=new RoleAssignmentSyncService(mock(TenantUserRepository.class),assignments,constraints,audit,userRepository());
            service.useClock(java.time.Clock.fixed(now,java.time.ZoneOffset.UTC));
            var source=mock(RoleAssignmentRepository.AssignmentSource.class);
            when(source.getAssignmentId()).thenReturn(81L);when(source.getRevision()).thenReturn(4L);
            when(source.getStatus()).thenReturn(kind==2?"DISABLED":"ACTIVE");
            when(source.getStartTime()).thenReturn(kind==1?wall.plusDays(1):wall.minusDays(2));
            when(source.getEndTime()).thenReturn(kind==0?wall.minusDays(1):wall.plusDays(3));
            when(assignments.findPlatformSourcesForUpdate(5L,42L,81L)).thenReturn(List.of(source));
            when(assignments.deleteExactPlatformSource(5L,42L,81L)).thenReturn(1);
            service.revokeExactPlatformSource(5L,42L,81L,4L);
            verify(assignments).deleteExactPlatformSource(5L,42L,81L);
            verify(assignments,never()).deleteUserPlatformRole(any(),any());verify(assignments,never()).saveAll(any());
            org.mockito.Mockito.verifyNoInteractions(constraints);
            verify(audit).logSuccess(eq(com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditEventType.ROLE_ASSIGNMENT_REPLACE),isNull(),eq(5L),eq(42L),eq("PLATFORM"),isNull(),org.mockito.ArgumentMatchers.contains("81"));
        }
    }

    @Test void exactRevocationRejectsMissingForeignOrChangedGenerationWithoutDeletingNewSource() {
        var assignments=mock(RoleAssignmentRepository.class);
        var service=new RoleAssignmentSyncService(mock(TenantUserRepository.class),assignments,mock(RoleConstraintService.class),mock(AuthorizationAuditService.class),userRepository());
        var changed=mock(RoleAssignmentRepository.AssignmentSource.class);
        when(changed.getAssignmentId()).thenReturn(81L);when(changed.getRevision()).thenReturn(5L);
        when(assignments.findPlatformSourcesForUpdate(5L,42L,81L)).thenReturn(List.of(changed),List.of());
        for(int i=0;i<2;i++)assertThatThrownBy(()->service.revokeExactPlatformSource(5L,42L,81L,4L)).isInstanceOf(BusinessException.class).hasMessageContaining("已变化或已撤销");
        verify(assignments,never()).deleteExactPlatformSource(any(),any(),any());verify(assignments,never()).deleteUserPlatformRole(any(),any());
    }

    @Test void exactRevocationPreservesOtherCurrentSourcesAndManagedRoleBoundary() {
        var assignments=mock(RoleAssignmentRepository.class);var constraints=mock(RoleConstraintService.class);
        var service=new RoleAssignmentSyncService(mock(TenantUserRepository.class),assignments,constraints,mock(AuthorizationAuditService.class),userRepository());
        var now=java.time.LocalDateTime.of(2026,11,10,0,0);service.useClock(java.time.Clock.fixed(now.toInstant(java.time.ZoneOffset.UTC),java.time.ZoneOffset.UTC));
        var source=mock(RoleAssignmentRepository.AssignmentSource.class);
        when(source.getAssignmentId()).thenReturn(81L);when(source.getRevision()).thenReturn(4L);when(source.getStatus()).thenReturn("ACTIVE");when(source.getStartTime()).thenReturn(now.minusDays(1));
        when(assignments.findPlatformSourcesForUpdate(5L,42L,81L)).thenReturn(List.of(source));
        when(assignments.findCurrentPlatformRoleIdsForUpdate(eq(5L),any())).thenReturn(List.of(42L,42L,99L));
        when(assignments.deleteExactPlatformSource(5L,42L,81L)).thenReturn(1);
        service.revokeExactPlatformSource(5L,42L,81L,4L);
        verify(constraints).validateCurrentAssignments(eq("USER"),eq(5L),isNull(),eq("PLATFORM"),isNull(),eq(List.of(42L,99L)),eq(now));
        when(assignments.findGovernanceProvisionForRoleCurrent("42")).thenReturn(List.of("managed"));
        assertThatThrownBy(()->service.precheckExactPlatformRevocation(5L,42L,81L,4L)).isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(assignments,org.mockito.Mockito.times(1)).deleteExactPlatformSource(any(),any(),any());
    }

    @Test void finiteWriteRejectsElapsedExpiryAndRevokeWithExpiryBeforeChangingAssignments() {
        var assignments=mock(RoleAssignmentRepository.class);
        var service=new RoleAssignmentSyncService(mock(TenantUserRepository.class),assignments,
            mock(RoleConstraintService.class),mock(AuthorizationAuditService.class),userRepository());
        var now=java.time.Instant.parse("2026-11-10T00:00:00Z");service.useClock(java.time.Clock.fixed(now,java.time.ZoneOffset.UTC));
        var boundary=java.time.LocalDateTime.ofInstant(now,java.time.ZoneOffset.UTC);
        assertThatThrownBy(()->service.applyUserPlatformRoleChange(5L,42L,"GRANT",boundary)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(()->service.applyUserPlatformRoleChange(5L,42L,"REVOKE",boundary.plusMinutes(1))).isInstanceOf(BusinessException.class);
        verify(assignments,never()).deleteUserPlatformRole(any(),any());verify(assignments,never()).saveAll(any());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void findActiveRoleIdsForUserInTenant_should_exclude_retired_organization_assignments() {
        TenantUserRepository tenantUserRepository = mock(TenantUserRepository.class);
        OrganizationUnitRepository organizationUnitRepository = mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepository = mock(UserUnitRepository.class);
        RoleAssignmentRepository roleAssignmentRepository = mock(RoleAssignmentRepository.class);
        RoleConstraintService roleConstraintService = mock(RoleConstraintService.class);
        AuthorizationAuditService auditService = mock(AuthorizationAuditService.class);
        RoleAssignmentSyncService service = new RoleAssignmentSyncService(tenantUserRepository,
                roleAssignmentRepository,
                roleConstraintService,
                auditService,
                userRepository());

        OrganizationUnit org = new OrganizationUnit();
        org.setId(100L);
        org.setTenantId(1L);
        org.setUnitType("ORG");

        OrganizationUnit dept = new OrganizationUnit();
        dept.setId(200L);
        dept.setTenantId(1L);
        dept.setUnitType("DEPT");
        dept.setParentId(100L);

        when(userUnitRepository.findUnitIdsByTenantIdAndUserIdAndStatus(1L, 5L, "ACTIVE"))
            .thenReturn(List.of(200L));
        when(organizationUnitRepository.findByIdAndTenantId(200L, 1L)).thenReturn(Optional.of(dept));
        when(organizationUnitRepository.findByIdAndTenantId(100L, 1L)).thenReturn(Optional.of(org));
        when(roleAssignmentRepository.findActiveAssignmentsForUserInTenant(eq(5L), eq(1L), any()))
            .thenReturn(List.of(
                assignment(5L, 10L, 1L, "TENANT", 1L),
                assignment(5L, 11L, 1L, "ORG", 100L),
                assignment(5L, 12L, 1L, "DEPT", 200L),
                assignment(5L, 13L, 1L, "DEPT", 201L)
            ));

        List<Long> result = service.findActiveRoleIdsForUserInTenant(5L, 1L);

        assertThat(result).containsExactly(10L);
    }

    @Test
    void findActiveUserIdsForRolesInTenant_should_only_include_native_tenant_users() {
        TenantUserRepository tenantUserRepository = mock(TenantUserRepository.class);
        OrganizationUnitRepository organizationUnitRepository = mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepository = mock(UserUnitRepository.class);
        RoleAssignmentRepository roleAssignmentRepository = mock(RoleAssignmentRepository.class);
        RoleConstraintService roleConstraintService = mock(RoleConstraintService.class);
        AuthorizationAuditService auditService = mock(AuthorizationAuditService.class);
        RoleAssignmentSyncService service = new RoleAssignmentSyncService(tenantUserRepository,
                roleAssignmentRepository,
                roleConstraintService,
                auditService,
                userRepository());

        OrganizationUnit org = new OrganizationUnit();
        org.setId(100L);
        org.setTenantId(1L);
        org.setUnitType("ORG");

        OrganizationUnit dept = new OrganizationUnit();
        dept.setId(200L);
        dept.setTenantId(1L);
        dept.setUnitType("DEPT");
        dept.setParentId(100L);

        when(roleAssignmentRepository.findActiveAssignmentsForRoleIdsInTenant(eq(java.util.Set.of(10L, 11L)), eq(1L), any()))
            .thenReturn(List.of(
                assignment(5L, 10L, 1L, "TENANT", 1L),
                assignment(6L, 10L, 1L, "ORG", 100L),
                assignment(7L, 11L, 1L, "DEPT", 200L),
                assignment(8L, 11L, 1L, "DEPT", 201L)
            ));
        when(userUnitRepository.findUnitIdsByTenantIdAndUserIdAndStatus(1L, 6L, "ACTIVE"))
            .thenReturn(List.of(200L));
        when(userUnitRepository.findUnitIdsByTenantIdAndUserIdAndStatus(1L, 7L, "ACTIVE"))
            .thenReturn(List.of(200L));
        when(userUnitRepository.findUnitIdsByTenantIdAndUserIdAndStatus(1L, 8L, "ACTIVE"))
            .thenReturn(List.of(202L));
        when(organizationUnitRepository.findByIdAndTenantId(200L, 1L)).thenReturn(Optional.of(dept));
        when(organizationUnitRepository.findByIdAndTenantId(202L, 1L)).thenReturn(Optional.empty());
        when(organizationUnitRepository.findByIdAndTenantId(100L, 1L)).thenReturn(Optional.of(org));

        List<Long> result = service.findActiveUserIdsForRolesInTenant(java.util.Set.of(10L, 11L), 1L);

        assertThat(result).containsExactly(5L);
    }









    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void applyUserPlatformRoleChanges_should_validate_before_delete_and_save() {
        TenantUserRepository tenantUserRepository = mock(TenantUserRepository.class);
        OrganizationUnitRepository organizationUnitRepository = mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepository = mock(UserUnitRepository.class);
        RoleAssignmentRepository roleAssignmentRepository = mock(RoleAssignmentRepository.class);
        RoleConstraintService roleConstraintService = mock(RoleConstraintService.class);
        AuthorizationAuditService auditService = mock(AuthorizationAuditService.class);
        RoleAssignmentSyncService service = new RoleAssignmentSyncService(tenantUserRepository,
                roleAssignmentRepository,
                roleConstraintService,
                auditService,
                userRepository());

        when(roleAssignmentRepository.findCurrentPlatformRoleIdsForUpdate(eq(5L), any())).thenReturn(List.of(8L));
        when(roleAssignmentRepository.findAllPlatformRoleIdsForUpdate(5L)).thenReturn(List.of(8L));

        service.applyUserPlatformRoleChanges(5L, new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(10L,11L),List.of(8L)), java.time.LocalDateTime.now());

        verify(roleConstraintService).validateCurrentAssignments(
            eq("USER"),
            eq(5L),
            isNull(),
            eq("PLATFORM"),
            isNull(),
            eq(List.of(10L,11L)),
            any(java.time.LocalDateTime.class)
        );
        verify(roleAssignmentRepository).deleteUserPlatformRole(5L, 8L);
        ArgumentCaptor<List<RoleAssignment>> captor = ArgumentCaptor.forClass((Class) List.class);
        verify(roleAssignmentRepository, times(2)).saveAll((Iterable<RoleAssignment>) captor.capture());
        assertThat(captor.getAllValues().stream().flatMap(List::stream).toList()).hasSize(2);
        assertThat(captor.getAllValues().stream().flatMap(List::stream).toList())
            .allSatisfy(assignment -> {
                assertThat(assignment.getTenantId()).isNull();
                assertThat(assignment.getScopeType()).isEqualTo("PLATFORM");
                assertThat(assignment.getScopeId()).isNull();
            });
    }

    @Test
    void applyUserPlatformRoleChanges_should_fail_and_not_delete_when_grant_validation_rejects() {
        TenantUserRepository tenantUserRepository = mock(TenantUserRepository.class);
        OrganizationUnitRepository organizationUnitRepository = mock(OrganizationUnitRepository.class);
        UserUnitRepository userUnitRepository = mock(UserUnitRepository.class);
        RoleAssignmentRepository roleAssignmentRepository = mock(RoleAssignmentRepository.class);
        RoleConstraintService roleConstraintService = mock(RoleConstraintService.class);
        AuthorizationAuditService auditService = mock(AuthorizationAuditService.class);
        RoleAssignmentSyncService service = new RoleAssignmentSyncService(tenantUserRepository,
                roleAssignmentRepository,
                roleConstraintService,
                auditService,
                userRepository());

        doThrow(new BusinessException(
            ErrorCode.RESOURCE_STATE_INVALID,
            "平台角色约束校验失败"
        )).when(roleConstraintService).validateCurrentAssignments(
            eq("USER"),
            eq(5L),
            isNull(),
            eq("PLATFORM"),
            isNull(),
            any(),
            any(java.time.LocalDateTime.class)
        );

        assertThatThrownBy(() -> service.applyUserPlatformRoleChanges(5L, new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(10L,11L),List.of()), java.time.LocalDateTime.now()))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("平台角色约束校验失败");

        verify(roleAssignmentRepository, never()).deleteUserPlatformRole(eq(5L), any());
        verify(roleAssignmentRepository, never()).saveAll(any());
    }



    private RoleAssignment assignment(Long principalId, Long roleId, Long tenantId, String scopeType, Long scopeId) {
        RoleAssignment assignment = new RoleAssignment();
        assignment.setPrincipalType("USER");
        assignment.setPrincipalId(principalId);
        assignment.setRoleId(roleId);
        assignment.setTenantId(tenantId);
        assignment.setScopeType(scopeType);
        assignment.setScopeId(scopeId);
        assignment.setStatus("ACTIVE");
        assignment.setStartTime(java.time.LocalDateTime.now().minusMinutes(5));
        assignment.setEndTime(null);
        return assignment;
    }
}
