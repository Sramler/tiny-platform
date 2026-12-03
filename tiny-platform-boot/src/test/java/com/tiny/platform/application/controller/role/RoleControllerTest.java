package com.tiny.platform.application.controller.role;

import com.tiny.platform.infrastructure.auth.role.domain.Role;
import com.tiny.platform.application.controller.role.RoleDefinitionRequest;
import com.tiny.platform.identityaccess.application.dto.role.RoleRequestDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleResponseDto;
import com.tiny.platform.infrastructure.auth.role.service.RoleService;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class RoleControllerTest {

    private RoleService roleService;
    private RoleController controller;

    @BeforeEach
    void setUp() {
        roleService = mock(RoleService.class);
        controller = new RoleController(roleService);
    }

    @Test
    void invalidCanonicalRoleCodeReturns400ForCreateAndEdit() throws Exception {
        when(roleService.create(any())).thenThrow(new IllegalArgumentException("Canonical role code required"));
        doThrow(new IllegalArgumentException("Canonical role code required")).when(roleService).update(eq(7L),any());
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
        String body="{\"code\":\"invalid-lowercase\",\"name\":\"Test\",\"enabled\":true}";
        for(var request:List.of(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/roles"),org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/sys/roles/7"))) {
            mvc.perform(request.contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("INVALID_ROLE_DEFINITION"));
        }
    }

    @Test
    void list_shouldDelegateAndWrapPageResponse() {
        RoleRequestDto query = new RoleRequestDto();
        RoleResponseDto dto = new RoleResponseDto(1L, "Admin", "ADMIN", "d", false, true, null, null);
        when(roleService.roles(eq(query), any(Pageable.class)))
            .thenReturn(new PageImpl<>(List.of(dto)));

        ResponseEntity<PageResponse<RoleResponseDto>> resp = controller.list(query, Pageable.unpaged());

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertEquals(1, resp.getBody().getContent().size());
        verify(roleService).roles(eq(query), any(Pageable.class));
    }

    @Test
    void get_whenNotFound_shouldReturn404() {
        when(roleService.roleDetail(9L)).thenReturn(Optional.empty());

        ResponseEntity<RoleResponseDto> resp = controller.get(9L);

        assertEquals(HttpStatus.NOT_FOUND, resp.getStatusCode());
        verify(roleService).roleDetail(9L);
    }

    @Test
    void get_whenFound_shouldMapToResponseDto() {
        RoleResponseDto role=new RoleResponseDto(2L,"Role","ROLE","desc",true,false,null,null);
        role.setRecordTenantId(7L);
        when(roleService.roleDetail(2L)).thenReturn(Optional.of(role));

        ResponseEntity<RoleResponseDto> resp = controller.get(2L);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertEquals(2L, resp.getBody().getId());
        assertEquals(7L, resp.getBody().getRecordTenantId());
        assertEquals("ROLE", resp.getBody().getCode());
        assertTrue(resp.getBody().isBuiltin());
        assertFalse(resp.getBody().isEnabled());
        verify(roleService).roleDetail(2L);
    }

    @Test
    void create_update_delete_shouldDelegate() {
        RoleDefinitionRequest dto = new RoleDefinitionRequest();
        RoleResponseDto created = new RoleResponseDto(1L, "n", "c", "d", false, true, null, null);
        when(roleService.create(dto)).thenReturn(1L);

        ResponseEntity<RoleController.CreatedRole> createResp = controller.create(dto);
        assertEquals(HttpStatus.CREATED, createResp.getStatusCode());
        verify(roleService).create(dto);

        RoleResponseDto updated = new RoleResponseDto(3L, "n2", "c2", "d2", false, true, null, null);
        ResponseEntity<Void> updateResp = controller.update(3L, dto);
        assertEquals(HttpStatus.NO_CONTENT, updateResp.getStatusCode());
        verify(roleService).update(3L, dto);

        ResponseEntity<Void> deleteResp = controller.delete(4L);
        assertEquals(HttpStatus.NO_CONTENT, deleteResp.getStatusCode());
        verify(roleService).delete(4L);
    }

    @Test
    void getAllRoles_shouldUseBoundedAuthorizedOptions() {
        RoleResponseDto dto = new RoleResponseDto(1L, "n", "c", "d", false, true, null, null);
        when(roleService.roleOptions()).thenReturn(List.of(dto));

        ResponseEntity<List<RoleResponseDto>> resp = controller.getAllRoles();

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertEquals(1, resp.getBody().size());
        verify(roleService).roleOptions();
    }

    @Test
    void rolePermissionsShouldDelegate() {
        when(roleService.getPermissionIdsByRoleId(10L)).thenReturn(List.of(8L,9L));
        ResponseEntity<List<Long>> permissions = controller.getRolePermissions(10L);
        assertEquals(List.of(8L, 9L), permissions.getBody());

        var delta = new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(8L,9L), List.of(10L));
        assertEquals(204,controller.changeRolePermissions(10L,new RolePermissionChangeRequest(delta.addPermissionIds(),delta.removePermissionIds())).getStatusCode().value());
        verify(roleService).changeRolePermissions(10L,delta);
    }

    @Test void rejectsAmbiguousPermissionDelta() {
        assertThrows(IllegalArgumentException.class, () -> new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(1L),List.of(1L)));
        assertThrows(IllegalArgumentException.class, () -> new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(),List.of()));
        verifyNoInteractions(roleService);
    }
}
