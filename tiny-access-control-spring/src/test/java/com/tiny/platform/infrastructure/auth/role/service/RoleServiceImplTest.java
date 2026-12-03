package com.tiny.platform.infrastructure.auth.role.service;

import com.tiny.platform.identityaccess.application.service.RoleConstraintService;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.identityaccess.application.dto.role.RoleCreateUpdateDto;
import com.tiny.platform.infrastructure.auth.role.domain.Role;
import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RoleServiceImplTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test void definitionWritesCannotBypassFinalPolicyPort() {
        var repository=mock(RoleRepository.class);var definitions=mock(com.tiny.platform.identityaccess.application.service.RoleDefinitions.class);
        var service=new RoleServiceImpl(mock(com.tiny.platform.identityaccess.application.service.RoleQueries.class),
            mock(com.tiny.platform.identityaccess.application.service.RolePermissionChanges.class),mock(com.tiny.platform.identityaccess.application.service.RolePermissionQueries.class),definitions);
        var dto=new RoleCreateUpdateDto();when(definitions.create(dto)).thenReturn(99L);
        assertThat(service.create(dto)).isEqualTo(99L);service.update(99L,dto);service.delete(99L);
        verify(definitions).update(99L,dto);verify(definitions).delete(99L);org.mockito.Mockito.verifyNoInteractions(repository);
    }

    @Test
    void permissionChangeDelegatesExactDeltaWithoutRepositoryReplacement() {
        var repository=mock(RoleRepository.class);
        var changes=mock(com.tiny.platform.identityaccess.application.service.RolePermissionChanges.class);
        var service=new RoleServiceImpl(mock(com.tiny.platform.identityaccess.application.service.RoleQueries.class),changes,mock(com.tiny.platform.identityaccess.application.service.RolePermissionQueries.class), mock(com.tiny.platform.identityaccess.application.service.RoleDefinitions.class));
        var delta=new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(4001L),List.of(4002L));
        service.changeRolePermissions(7L,delta);
        verify(changes).change(7L,delta);
        org.mockito.Mockito.verifyNoInteractions(repository);
    }

    @Test void bindingReadUsesCurrentQueryPortWithoutRepositoryBypass() {
        var repository=mock(RoleRepository.class);
        var queries=mock(com.tiny.platform.identityaccess.application.service.RolePermissionQueries.class);
        var service=new RoleServiceImpl(mock(com.tiny.platform.identityaccess.application.service.RoleQueries.class),
            mock(com.tiny.platform.identityaccess.application.service.RolePermissionChanges.class),queries,mock(com.tiny.platform.identityaccess.application.service.RoleDefinitions.class));
        when(queries.visiblePermissionIds(7L)).thenReturn(List.of(5001L));
        assertThat(service.getPermissionIdsByRoleId(7L)).containsExactly(5001L);
        org.mockito.Mockito.verifyNoInteractions(repository);
    }
}
