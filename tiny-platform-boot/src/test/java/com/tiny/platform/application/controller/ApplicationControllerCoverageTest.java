package com.tiny.platform.application.controller;

import com.tiny.platform.application.controller.idempotent.controller.IdempotentConsoleController;
import com.tiny.platform.application.controller.idempotent.controller.IdempotentMetricsController;
import com.tiny.platform.application.controller.menu.MenuController;
import com.tiny.platform.application.controller.role.RoleController;
import com.tiny.platform.infrastructure.auth.resource.domain.Resource;
import com.tiny.platform.infrastructure.auth.resource.dto.ResourceResponseDto;
import com.tiny.platform.infrastructure.auth.role.domain.Role;
import com.tiny.platform.application.controller.role.RoleDefinitionRequest;
import com.tiny.platform.identityaccess.application.dto.role.RoleRequestDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleResponseDto;
import com.tiny.platform.infrastructure.auth.role.service.RoleService;
import com.tiny.platform.infrastructure.core.dto.PageResponse;
import com.tiny.platform.infrastructure.idempotent.console.dto.IdempotentPage;
import com.tiny.platform.infrastructure.idempotent.metrics.IdempotentMetricsService;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.entity.Tenant;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ApplicationControllerCoverageTest {

    @Test
    void menuController_should_cover_management_queries() {
        var service = mock(com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration.class,
            org.mockito.Mockito.withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var controller = new MenuController(service,mock(com.tiny.platform.application.controller.menu.runtime.MenuRuntimeTreeService.class));
        var query = new com.tiny.platform.accesscontrol.adapter.web.dto.MenuQuery(null,null,null,null,null,20,0);
        when(service.list(query)).thenReturn(List.of());
        assertThat(controller.getMenus(query).getBody()).isEmpty();
        when(service.nameExists("menu",7L)).thenReturn(true);
        assertThat(controller.checkNameExists("menu",7L).getBody()).containsEntry("exists",true);
        assertThat(controller.deleteMenu(7L).getStatusCode().value()).isEqualTo(204);
        verify(service).delete(7L);
    }

    @Test
    void roleController_should_cover_crud_assignment_and_not_found() {
        RoleService roleService = mock(RoleService.class);
        RoleController controller = new RoleController(roleService);
        RoleRequestDto query = new RoleRequestDto();
        Pageable pageable = PageRequest.of(0, 10);
        RoleDefinitionRequest dto = new RoleDefinitionRequest();
        RoleResponseDto responseDto = new RoleResponseDto(1L, "Admin", "ROLE_ADMIN", "desc", true, true,
            LocalDateTime.of(2026, 3, 1, 10, 0), LocalDateTime.of(2026, 3, 1, 11, 0));
        PageImpl<RoleResponseDto> page = new PageImpl<>(List.of(responseDto), pageable, 1);
        Role role = new Role();
        role.setId(2L);
        role.setName("User");
        role.setCode("ROLE_USER");
        role.setDescription("user");
        role.setBuiltin(false);
        role.setEnabled(true);
        role.setCreatedAt(LocalDateTime.of(2026, 3, 2, 9, 0));
        role.setUpdatedAt(LocalDateTime.of(2026, 3, 2, 10, 0));

        when(roleService.roles(query, pageable)).thenReturn(page);
        when(roleService.roleDetail(2L)).thenReturn(Optional.of(new RoleResponseDto(2L,"User","ROLE_USER","user",false,true,null,null)));
        when(roleService.roleDetail(99L)).thenReturn(Optional.empty());
        when(roleService.create(dto)).thenReturn(1L);
        when(roleService.getPermissionIdsByRoleId(1L)).thenReturn(List.of(20L, 21L));
        when(roleService.roleOptions()).thenReturn(page.getContent());

        PageResponse<RoleResponseDto> listBody = controller.list(query, pageable).getBody();
        assertThat(listBody).isNotNull();
        assertThat(listBody.getContent()).containsExactly(responseDto);
        assertThat(listBody.getTotalElements()).isEqualTo(1);

        RoleResponseDto getBody = controller.get(2L).getBody();
        assertThat(getBody).isNotNull();
        assertThat(getBody.getId()).isEqualTo(2L);
        assertThat(getBody.getName()).isEqualTo("User");
        assertThat(controller.get(99L).getStatusCode().value()).isEqualTo(404);

        assertThat(controller.create(dto).getBody().id()).isEqualTo(1L);
        assertThat(controller.update(3L, dto).getStatusCode().value()).isEqualTo(204);

        assertThat(controller.delete(4L).getStatusCode().value()).isEqualTo(204);
        verify(roleService).delete(4L);

        assertThat(controller.getAllRoles().getBody()).containsExactly(responseDto);


        assertThat(controller.getRolePermissions(1L).getBody()).containsExactly(20L, 21L);
        assertThat(controller.changeRolePermissions(1L, new com.tiny.platform.application.controller.role.RolePermissionChangeRequest(List.of(20L),List.of())).getStatusCode().value()).isEqualTo(204);
        verify(roleService).changeRolePermissions(1L, new com.tiny.platform.identityaccess.application.dto.role.RolePermissionDelta(List.of(20L),List.of()));
    }

    @Test
    void idempotent_metrics_controller_should_cover_endpoints() {
        var metricsQueries = mock(com.tiny.platform.application.idempotent.pbac.PbacIdempotentMetricsQueries.class, org.mockito.Mockito.withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var snapshot = new IdempotentMetricsService(new SimpleMeterRegistry()).snapshot();
        when(metricsQueries.summary(null)).thenReturn(snapshot);
        when(metricsQueries.mq(null)).thenReturn(snapshot);
        when(metricsQueries.topScopes(null,15)).thenReturn(new IdempotentMetricsService.TopScopes(
            snapshot.windowMinutes(), snapshot.windowStartEpochMillis(), snapshot.windowEndEpochMillis(), List.of()));
        IdempotentMetricsController metricsController = new IdempotentMetricsController(metricsQueries);

        assertThat(metricsController.getMetrics(null).getBody())
            .containsEntry("success", true)
            .containsEntry("message", "OK")
            .containsEntry("hitCount", 0L)
            .containsEntry("passCount", 0L)
            .containsEntry("rejectCount", 0L)
            .containsEntry("conflictRate", 0.0);
        assertThat(metricsController.getTopKeys(15, null).getBody())
            .containsEntry("message", "OK")
            .containsEntry("limit", 15)
            .containsEntry("topKeys", List.of());
        assertThat(metricsController.getMqMetrics(null).getBody())
            .containsEntry("message", "OK")
            .containsEntry("successCount", 0L)
            .containsEntry("failureCount", 0L)
            .containsEntry("duplicateRate", 0.0);
    }

    @Test
    void idempotent_console_controller_usesFinalExecutor() {
        var service=mock(com.tiny.platform.application.idempotent.pbac.PbacIdempotentConsole.class,
            org.mockito.Mockito.withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var controller=new IdempotentConsoleController(service);
        var command=new com.tiny.platform.application.idempotent.pbac.IdempotentConsoleCommands.Rule("orders",null,null,true,30);
        when(service.createRule(command)).thenReturn(4L);
        assertThat(controller.createRule(command)).containsEntry("id",4L);
        controller.deleteRule(4L);verify(service).deleteRule(4L);
    }

    private static ResourceResponseDto resourceResponse(Long id, String name) {
        ResourceResponseDto dto = new ResourceResponseDto();
        dto.setId(id);
        dto.setName(name);
        dto.setTitle(name);
        return dto;
    }

    private static Resource resource(Long id, String name) {
        Resource resource = new Resource();
        resource.setId(id);
        resource.setName(name);
        resource.setTitle(name);
        return resource;
    }
}
