package com.tiny.platform.application.controller.user;

import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserCreateDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserDetailDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserListItemDto;
import com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserRoleDto;
import com.tiny.platform.infrastructure.auth.user.service.PlatformUserManagementService;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class PlatformUserManagementControllerTest {

    private PlatformUserManagementService platformUserManagementService;
    private PlatformUserManagementController controller;

    @BeforeEach
    void setUp() {
        platformUserManagementService = mock(PlatformUserManagementService.class);
        controller = new PlatformUserManagementController(platformUserManagementService);
    }

    @Test
    void accountReferences_shouldReuseFilteredListAndExposeOnlySelectionFields() throws Exception {
        var page = PageRequest.of(0, 20, org.springframework.data.domain.Sort.by("userId").ascending());
        when(platformUserManagementService.list("admin", null, null, page)).thenReturn(
            new PageImpl<>(List.of(new PlatformUserListItemDto(
                9007199254740993L, "admin", "nickname", "Account", true, true, "ACTIVE", true,
                LocalDateTime.of(2026, 11, 4, 0, 0), "17")), page, 1));
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/platform/users/reference-options").param("keyword", " admin "))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].userId").value("9007199254740993"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].username").value("admin"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].displayName").value("Account"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].length()").value(3))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].builtin").doesNotExist())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].platformStatus").doesNotExist())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].revision").doesNotExist());
        verify(platformUserManagementService).list("admin", null, null, page);
    }

    @Test
    void accountReferences_shouldRejectBlankAndOversizedSearchBeforeQuery() {
        for (var keyword : List.of("", " ", "x".repeat(129))) {
            assertThatThrownBy(() -> controller.referenceOptions(keyword))
                .isInstanceOf(BusinessException.class);
        }
        verifyNoInteractions(platformUserManagementService);
    }

    @Test
    void list_shouldDelegateToService() {
        when(platformUserManagementService.list("platform", true, "ACTIVE", PageRequest.of(0, 10)))
            .thenReturn(new PageImpl<>(
                List.of(new PlatformUserListItemDto(
                    9L, "platform_admin", "平台管理员", "平台管理员", true, true, "ACTIVE", true, LocalDateTime.now(), "1"
                )),
                PageRequest.of(0, 10),
                1
            ));

        ResponseEntity<?> response = controller.list("platform", true, "ACTIVE", PageRequest.of(0, 10));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(platformUserManagementService).list("platform", true, "ACTIVE", PageRequest.of(0, 10));
    }

    @Test
    void get_shouldReturnNotFoundWhenMissing() {
        when(platformUserManagementService.get(88L)).thenReturn(Optional.empty());

        ResponseEntity<PlatformUserDetailDto> response = controller.get(88L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void create_shouldRejectMissingUserId() {
        assertThatThrownBy(() -> controller.create(new PlatformUserManagementController.PlatformUserCreateRequest(null, "平台管理员", "ACTIVE")))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("userId");
        verifyNoInteractions(platformUserManagementService);
    }

    @Test
    void create_shouldDelegateToService() {
        var response=controller.create(new PlatformUserManagementController.PlatformUserCreateRequest(9L,"平台管理员","ACTIVE"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(response.getBody()).isNull();
        verify(platformUserManagementService).create(new PlatformUserCreateDto(9L, "平台管理员", "ACTIVE"));
    }

    @Test
    void updateStatus_shouldRejectMissingStatus() {
        assertThatThrownBy(() -> controller.updateStatus(9L, new PlatformUserManagementController.PlatformUserStatusUpdateRequest(" ")))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("status");
        verifyNoInteractions(platformUserManagementService);
    }

    @Test
    void updateStatus_shouldDelegateWithoutReturningPersonalData() {

        ResponseEntity<Void> response = controller.updateStatus(
            9L,
            new PlatformUserManagementController.PlatformUserStatusUpdateRequest("DISABLED")
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(platformUserManagementService).updateStatus(9L,"DISABLED");
    }

    @Test
    void getRoles_shouldDelegateToService() {
        when(platformUserManagementService.getRoles(9L)).thenReturn(List.of(
            new PlatformUserRoleDto(1L, "ROLE_PLATFORM_ADMIN", "平台管理员", "desc", true, false)
        ));

        ResponseEntity<List<PlatformUserRoleDto>> response = controller.getRoles(9L);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(1);
        verify(platformUserManagementService).getRoles(9L);
    }

    @Test
    void changeRoles_shouldRejectMissingDelta() {
        assertThatThrownBy(() -> controller.changeRoles(9L, new PlatformUserManagementController.PlatformUserRolesChangeRequest(null, List.of())))
            .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(platformUserManagementService);
    }

    @Test
    void changeRoles_shouldDelegateExactDeltaWithoutReturningFilteredRoles() {
        var delta = new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(1L), List.of(2L));
        var response = controller.changeRoles(9L, new PlatformUserManagementController.PlatformUserRolesChangeRequest(delta.addRoleIds(), delta.removeRoleIds()));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(platformUserManagementService).changeRoles(9L, delta);
        controller.precheckRoleChange(9L, new PlatformUserManagementController.PlatformUserRolesChangeRequest(delta.addRoleIds(), delta.removeRoleIds()));
        verify(platformUserManagementService).precheckRoleChange(9L, delta);
    }
}
