package com.tiny.platform.application.controller.role;

import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.dto.role.RoleCardinalityRuleUpsertDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleHierarchyEdgeUpsertDto;
import com.tiny.platform.identityaccess.application.dto.role.RoleMutexRuleUpsertDto;
import com.tiny.platform.identityaccess.application.dto.role.RolePrerequisiteRuleUpsertDto;
import com.tiny.platform.infrastructure.auth.role.service.RoleConstraintRuleAdminService;
import com.tiny.platform.infrastructure.auth.role.service.RoleConstraintViolationLogQueryService;
import com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.data.autoconfigure.web.DataWebAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = WebEnvironment.MOCK, classes = RoleConstraintRuleControllerRbacIntegrationTest.RbacTestApp.class)
@AutoConfigureMockMvc
@ActiveProfiles("rbac-test")
@SuppressWarnings({"null", "removal"})
class RoleConstraintRuleControllerRbacIntegrationTest {

    @SpringBootConfiguration
    @Import({
        RbacTestConfig.class,
        RoleConstraintRuleController.class,
        OAuthServerExceptionHandler.class,
        DataWebAutoConfiguration.class,
        HttpMessageConvertersAutoConfiguration.class,
        WebMvcAutoConfiguration.class
    })
    static class RbacTestApp {}

    @TestConfiguration
    @Profile("rbac-test")
    @EnableWebSecurity
    @EnableMethodSecurity
    static class RbacTestConfig {

        @Bean
        public SecurityFilterChain testSecurityFilterChain(HttpSecurity http) throws Exception {
            http.csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(c -> c.anyRequest().permitAll());
            return http.build();
        }
    }

    @MockitoBean
    private RoleConstraintRuleAdminService adminService;

    @MockitoBean
    private com.tiny.platform.infrastructure.auth.role.service.RoleConstraintReadService ruleQueries;

    @MockitoBean
    private RoleConstraintViolationLogQueryService violationLogQueryService;

    @jakarta.annotation.Resource
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void upsertHierarchy_propagatesFinalPolicyDenial() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.security.access.AccessDeniedException("final mutation denied")).when(adminService).upsertRoleHierarchyEdge(any(),any(),any());
        TenantContext.setActiveTenantId(1L);
        try {
            RoleHierarchyEdgeUpsertDto dto = new RoleHierarchyEdgeUpsertDto();
            dto.setChildRoleId(10L);
            dto.setParentRoleId(11L);

            mockMvc.perform(post("/sys/role-constraints/hierarchy")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(dto))
                    .with(user("role-editor").authorities(new SimpleGrantedAuthority("system:role:edit"))))
                .andExpect(status().isForbidden());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void upsertHierarchy_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            doNothing().when(adminService).upsertRoleHierarchyEdge(any(), any(), any());

            RoleHierarchyEdgeUpsertDto dto = new RoleHierarchyEdgeUpsertDto();
            dto.setChildRoleId(10L);
            dto.setParentRoleId(11L);

            mockMvc.perform(post("/sys/role-constraints/hierarchy")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(dto))
                    .with(user("role-constraint-editor").authorities(new SimpleGrantedAuthority("system:role:constraint:edit"))))
                .andExpect(status().isOk());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listHierarchy_propagatesFinalPolicyDenial() throws Exception {
        when(ruleQueries.hierarchy(false)).thenThrow(new org.springframework.security.access.AccessDeniedException("final query denied"));
        TenantContext.setActiveTenantId(1L);
        try {
            mockMvc.perform(get("/sys/role-constraints/hierarchy")
                    .with(user("role-reader").authorities(new SimpleGrantedAuthority("system:role:list"))))
                .andExpect(status().isForbidden());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listHierarchy_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            when(ruleQueries.hierarchy(false)).thenReturn(java.util.List.of());

            mockMvc.perform(get("/sys/role-constraints/hierarchy")
                    .with(user("role-constraint-viewer").authorities(new SimpleGrantedAuthority("system:role:constraint:view"))))
                .andExpect(status().isOk());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void deleteHierarchy_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            doNothing().when(adminService).deleteRoleHierarchyEdge(any(), any(), any());

            mockMvc.perform(delete("/sys/role-constraints/hierarchy")
                    .param("childRoleId", "10")
                    .param("parentRoleId", "11")
                    .with(user("role-constraint-editor").authorities(new SimpleGrantedAuthority("system:role:constraint:edit"))))
                .andExpect(status().isNoContent());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listHierarchy_returnsBadRequest_whenTenantMissing() throws Exception {
        TenantContext.clear();
        mockMvc.perform(get("/sys/role-constraints/hierarchy")
                .with(user("role-constraint-viewer").authorities(new SimpleGrantedAuthority("system:role:constraint:view"))))
            .andExpect(status().isBadRequest());
    }

    @Test
    void upsertMutex_propagatesFinalPolicyDenial() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.security.access.AccessDeniedException("final mutation denied")).when(adminService).upsertRoleMutex(any(),any(),any());
        TenantContext.setActiveTenantId(1L);
        try {
            RoleMutexRuleUpsertDto dto = new RoleMutexRuleUpsertDto();
            dto.setRoleIdA(10L);
            dto.setRoleIdB(11L);

            mockMvc.perform(post("/sys/role-constraints/mutex")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(dto))
                    .with(user("role-editor").authorities(new SimpleGrantedAuthority("system:role:edit"))))
                .andExpect(status().isForbidden());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void upsertMutex_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            doNothing().when(adminService).upsertRoleMutex(any(), any(), any());

            RoleMutexRuleUpsertDto dto = new RoleMutexRuleUpsertDto();
            dto.setRoleIdA(10L);
            dto.setRoleIdB(11L);

            mockMvc.perform(post("/sys/role-constraints/mutex")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(dto))
                    .with(user("role-constraint-editor").authorities(new SimpleGrantedAuthority("system:role:constraint:edit"))))
                .andExpect(status().isOk());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listMutex_propagatesFinalPolicyDenial() throws Exception {
        when(ruleQueries.mutex(false)).thenThrow(new org.springframework.security.access.AccessDeniedException("final query denied"));
        TenantContext.setActiveTenantId(1L);
        try {
            mockMvc.perform(get("/sys/role-constraints/mutex")
                    .with(user("role-reader").authorities(new SimpleGrantedAuthority("system:role:list"))))
                .andExpect(status().isForbidden());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listMutex_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            when(ruleQueries.mutex(false)).thenReturn(java.util.List.of());

            mockMvc.perform(get("/sys/role-constraints/mutex")
                    .with(user("role-constraint-viewer").authorities(new SimpleGrantedAuthority("system:role:constraint:view"))))
                .andExpect(status().isOk());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void deleteMutex_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            doNothing().when(adminService).deleteRoleMutex(any(), any(), any());

            mockMvc.perform(delete("/sys/role-constraints/mutex")
                    .param("roleIdA", "10")
                    .param("roleIdB", "11")
                    .with(user("role-constraint-editor").authorities(new SimpleGrantedAuthority("system:role:constraint:edit"))))
                .andExpect(status().isNoContent());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listMutex_returnsBadRequest_whenTenantMissing() throws Exception {
        TenantContext.clear();
        mockMvc.perform(get("/sys/role-constraints/mutex")
                .with(user("role-constraint-viewer").authorities(new SimpleGrantedAuthority("system:role:constraint:view"))))
            .andExpect(status().isBadRequest());
    }

    @Test
    void upsertPrerequisite_propagatesFinalPolicyDenial() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.security.access.AccessDeniedException("final mutation denied")).when(adminService).upsertRolePrerequisite(any(),any(),any());
        TenantContext.setActiveTenantId(1L);
        try {
            RolePrerequisiteRuleUpsertDto dto = new RolePrerequisiteRuleUpsertDto();
            dto.setRoleId(10L);
            dto.setRequiredRoleId(11L);

            mockMvc.perform(post("/sys/role-constraints/prerequisite")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(dto))
                    .with(user("role-editor").authorities(new SimpleGrantedAuthority("system:role:edit"))))
                .andExpect(status().isForbidden());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void upsertPrerequisite_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            doNothing().when(adminService).upsertRolePrerequisite(any(), any(), any());

            RolePrerequisiteRuleUpsertDto dto = new RolePrerequisiteRuleUpsertDto();
            dto.setRoleId(10L);
            dto.setRequiredRoleId(11L);

            mockMvc.perform(post("/sys/role-constraints/prerequisite")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(dto))
                    .with(user("role-constraint-editor").authorities(new SimpleGrantedAuthority("system:role:constraint:edit"))))
                .andExpect(status().isOk());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listPrerequisite_propagatesFinalPolicyDenial() throws Exception {
        when(ruleQueries.prerequisite(false)).thenThrow(new org.springframework.security.access.AccessDeniedException("final query denied"));
        TenantContext.setActiveTenantId(1L);
        try {
            mockMvc.perform(get("/sys/role-constraints/prerequisite")
                    .with(user("role-reader").authorities(new SimpleGrantedAuthority("system:role:list"))))
                .andExpect(status().isForbidden());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listPrerequisite_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            when(ruleQueries.prerequisite(false)).thenReturn(java.util.List.of());

            mockMvc.perform(get("/sys/role-constraints/prerequisite")
                    .with(user("role-constraint-viewer").authorities(new SimpleGrantedAuthority("system:role:constraint:view"))))
                .andExpect(status().isOk());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void deletePrerequisite_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            doNothing().when(adminService).deleteRolePrerequisite(any(), any(), any());

            mockMvc.perform(delete("/sys/role-constraints/prerequisite")
                    .param("roleId", "10")
                    .param("requiredRoleId", "11")
                    .with(user("role-constraint-editor").authorities(new SimpleGrantedAuthority("system:role:constraint:edit"))))
                .andExpect(status().isNoContent());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listPrerequisite_returnsBadRequest_whenTenantMissing() throws Exception {
        TenantContext.clear();
        mockMvc.perform(get("/sys/role-constraints/prerequisite")
                .with(user("role-constraint-viewer").authorities(new SimpleGrantedAuthority("system:role:constraint:view"))))
            .andExpect(status().isBadRequest());
    }

    @Test
    void upsertCardinality_propagatesFinalPolicyDenial() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.security.access.AccessDeniedException("final mutation denied")).when(adminService).upsertRoleCardinality(any(),any(),any(),org.mockito.ArgumentMatchers.anyInt());
        TenantContext.setActiveTenantId(1L);
        try {
            RoleCardinalityRuleUpsertDto dto = new RoleCardinalityRuleUpsertDto();
            dto.setRoleId(10L);
            dto.setScopeType("TENANT");
            dto.setMaxAssignments(1);

            mockMvc.perform(post("/sys/role-constraints/cardinality")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(dto))
                    .with(user("role-editor").authorities(new SimpleGrantedAuthority("system:role:edit"))))
                .andExpect(status().isForbidden());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void upsertCardinality_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            doNothing().when(adminService).upsertRoleCardinality(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt());

            RoleCardinalityRuleUpsertDto dto = new RoleCardinalityRuleUpsertDto();
            dto.setRoleId(10L);
            dto.setScopeType("TENANT");
            dto.setMaxAssignments(1);

            mockMvc.perform(post("/sys/role-constraints/cardinality")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(dto))
                    .with(user("role-constraint-editor").authorities(new SimpleGrantedAuthority("system:role:constraint:edit"))))
                .andExpect(status().isOk());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listCardinality_propagatesFinalPolicyDenial() throws Exception {
        when(ruleQueries.cardinality(false)).thenThrow(new org.springframework.security.access.AccessDeniedException("final query denied"));
        TenantContext.setActiveTenantId(1L);
        try {
            mockMvc.perform(get("/sys/role-constraints/cardinality")
                    .with(user("role-reader").authorities(new SimpleGrantedAuthority("system:role:list"))))
                .andExpect(status().isForbidden());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listCardinality_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            when(ruleQueries.cardinality(false)).thenReturn(java.util.List.of());

            mockMvc.perform(get("/sys/role-constraints/cardinality")
                    .with(user("role-constraint-viewer").authorities(new SimpleGrantedAuthority("system:role:constraint:view"))))
                .andExpect(status().isOk());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void deleteCardinality_allowsPermissionAssignAuthority() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            doNothing().when(adminService).deleteRoleCardinality(any(), any(), any());

            mockMvc.perform(delete("/sys/role-constraints/cardinality")
                    .param("roleId", "10")
                    .param("scopeType", "TENANT")
                    .with(user("role-constraint-editor").authorities(new SimpleGrantedAuthority("system:role:constraint:edit"))))
                .andExpect(status().isNoContent());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listCardinality_returnsBadRequest_whenTenantMissing() throws Exception {
        TenantContext.clear();
        mockMvc.perform(get("/sys/role-constraints/cardinality")
                .with(user("role-constraint-viewer").authorities(new SimpleGrantedAuthority("system:role:constraint:view"))))
            .andExpect(status().isBadRequest());
    }

    @Test
    void listViolations_propagatesFinalQueryDenial() throws Exception {
        TenantContext.setActiveTenantId(1L);
        when(violationLogQueryService.query(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
            .thenThrow(new org.springframework.security.access.AccessDeniedException("current policy denied"));
        try {
            mockMvc.perform(get("/sys/role-constraints/violations")
                    .with(user("role-reader").authorities(new SimpleGrantedAuthority("system:role:list"))))
                .andExpect(status().isForbidden());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listViolations_delegatesToFinalQueryPort() throws Exception {
        TenantContext.setActiveTenantId(1L);
        try {
            when(violationLogQueryService.query(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(org.springframework.data.domain.Page.empty());

            mockMvc.perform(get("/sys/role-constraints/violations")
                    .with(user("role-constraint-violation-viewer").authorities(new SimpleGrantedAuthority("access:role-constraint:violations:read"))))
                .andExpect(status().isOk());
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void listViolations_returnsBadRequest_whenTenantMissing() throws Exception {
        TenantContext.clear();
        mockMvc.perform(get("/sys/role-constraints/violations")
                .with(user("role-constraint-violation-viewer").authorities(new SimpleGrantedAuthority("access:role-constraint:violations:read"))))
            .andExpect(status().isBadRequest());
    }
}
