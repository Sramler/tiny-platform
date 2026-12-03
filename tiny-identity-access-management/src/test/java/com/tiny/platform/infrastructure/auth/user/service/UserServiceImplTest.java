package com.tiny.platform.infrastructure.auth.user.service;

import com.tiny.platform.core.oauth.security.AuthUserResolutionService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.auth.user.domain.User;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserServiceImplTest {
    @AfterEach void cleanup(){TenantContext.clear();}
    @Test void resolvesTenantOnlyFromExplicitExactScope(){
        var reader=mock(AuthUserResolutionService.class);var user=new User();user.setId(7L);
        when(reader.resolveUserRecordInActiveTenant("account7",3L)).thenReturn(Optional.of(user));
        TenantContext.setActiveTenantId(3L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(3L);
        assertThat(new UserServiceImpl(reader).findByUsername("account7")).contains(user);
        verify(reader).resolveUserRecordInActiveTenant("account7",3L);verifyNoMoreInteractions(reader);
    }
    @Test void resolvesPlatformOnlyFromEmptyNativePair(){
        var reader=mock(AuthUserResolutionService.class);var user=new User();user.setId(7L);
        when(reader.resolveUserRecordInPlatform("account7")).thenReturn(Optional.of(user));
        TenantContext.setActiveScopeType("PLATFORM");
        assertThat(new UserServiceImpl(reader).findByUsername("account7")).contains(user);
        verify(reader).resolveUserRecordInPlatform("account7");verifyNoMoreInteractions(reader);
    }
    @Test void rejectsMissingMismatchedAndRetiredScopesBeforeLookup(){
        var reader=mock(AuthUserResolutionService.class);var service=new UserServiceImpl(reader);
        assertThatThrownBy(()->service.findByUsername("account7")).isInstanceOf(IllegalStateException.class);
        TenantContext.setActiveTenantId(3L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(4L);
        assertThatThrownBy(()->service.findByUsername("account7")).isInstanceOf(IllegalStateException.class);
        TenantContext.setActiveScopeType("DEPT");
        assertThatThrownBy(()->service.findByUsername("account7")).isInstanceOf(IllegalStateException.class);
        TenantContext.setActiveScopeType("PLATFORM");
        assertThatThrownBy(()->service.findByUsername("account7")).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(reader);
    }
}
