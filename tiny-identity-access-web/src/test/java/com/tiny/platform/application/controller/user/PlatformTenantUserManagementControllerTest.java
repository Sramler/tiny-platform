package com.tiny.platform.application.controller.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tiny.platform.infrastructure.auth.user.dto.ScopedUserQuery;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformTenantUserQueries.MemberSummary;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcPlatformTenantUserQueries;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class PlatformTenantUserManagementControllerTest {

    private JdbcPlatformTenantUserQueries platformTenantUserManagementService;
    private PlatformTenantUserManagementController controller;

    @BeforeEach
    void setUp() {
        platformTenantUserManagementService = mock(JdbcPlatformTenantUserQueries.class,org.mockito.Mockito.withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        controller = new PlatformTenantUserManagementController(
            platformTenantUserManagementService
        );
    }

    @Test
    void list_shouldDelegateToFinalPbacAndDisableCaching() {
        ScopedUserQuery query = new ScopedUserQuery("alice",null);
        PageRequest pageable = PageRequest.of(0, 10);
        MemberSummary dto = new MemberSummary("9","owned9","alice","Alice","29","ACTIVE",true,"1");
        when(platformTenantUserManagementService.list(7L, query, pageable))
            .thenReturn(new PageImpl<>(List.of(dto), pageable, 1));

        ResponseEntity<PageResponse<MemberSummary>> response = controller.list(7L, query, pageable);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        assertThat(response.getBody().getContent()).containsExactly(dto);
        verify(platformTenantUserManagementService).list(7L, query, pageable);
    }

    @Test
    void get_shouldReturnNotFoundWhenUserMissing() {
        when(platformTenantUserManagementService.get(7L, 99L)).thenReturn(Optional.empty());

        ResponseEntity<MemberSummary> response = controller.get(7L, 99L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void get_shouldReturnDetailWhenUserExists() {
        MemberSummary dto = new MemberSummary("9","owned9","alice","Alice","29","ACTIVE",true,"1");
        when(platformTenantUserManagementService.get(7L, 9L)).thenReturn(Optional.of(dto));

        ResponseEntity<MemberSummary> response = controller.get(7L, 9L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(dto);
    }
}
