package com.tiny.platform.identityaccess.adapter.web.user;

import com.tiny.platform.identityaccess.adapter.web.role.PlatformRoleLookupController;
import com.tiny.platform.application.controller.user.PlatformUserManagementController;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.identityaccess.application.service.PlatformRoleLookupService;
import com.tiny.platform.infrastructure.auth.user.service.PlatformUserManagementService;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    classes = PlatformUserManagementApiEndpointGuardRealControllerIntegrationTest.TestApp.class,
    properties = "spring.autoconfigure.exclude=org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration"
)
@AutoConfigureMockMvc
@ActiveProfiles("rbac-test")
class PlatformUserManagementApiEndpointGuardRealControllerIntegrationTest {

    private static final String REQUIRED_AUTH = "platform:user:list";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PlatformUserManagementService platformUserManagementService;

    @Autowired
    private PlatformRoleLookupService platformRoleLookupService;

    @BeforeEach
    void setUp() {
        Mockito.reset(platformUserManagementService, platformRoleLookupService);
        TenantContext.clear();
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        TenantContext.setTenantSource(TenantContext.SOURCE_UNKNOWN);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void platformUsers_realController_returnsApplicationProjectionAfterAdmission() throws Exception {
        when(platformUserManagementService.list(org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
            org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any(Pageable.class)))
            .thenReturn(Page.empty());

        mockMvc.perform(get("/platform/users")
                .accept(MediaType.APPLICATION_JSON)
                .with(user("platform-admin").authorities(new SimpleGrantedAuthority(REQUIRED_AUTH))))
            .andExpect(status().isOk());
    }

    @Test
    void platformUsers_realController_admissionDoesNotUseCachedPermission() throws Exception {
        when(platformUserManagementService.list(org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
            org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any(Pageable.class)))
            .thenReturn(Page.empty());

        mockMvc.perform(get("/platform/users")
                .accept(MediaType.APPLICATION_JSON)
                .with(user("platform-viewer")))
            .andExpect(status().isOk());
    }

    @Test
    void platformUserDetail_realController_returnsDedicatedProfileProjection() throws Exception {
        when(platformUserManagementService.get(9L)).thenReturn(java.util.Optional.of(
            new com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserDetailDto(
                9L,
                "platform_admin",
                "平台管理员",
                "平台管理员",
                "platform@example.com",
                "13800000000",
                false,
                true,
                true,
                true,
                true,
                "ACTIVE",
                true,
                java.time.LocalDateTime.now(),
                java.time.LocalDateTime.now(),
                java.time.LocalDateTime.now()
            )
        ));

        mockMvc.perform(get("/platform/users/9")
                .accept(MediaType.APPLICATION_JSON)
                .with(user("platform-reader").authorities(new SimpleGrantedAuthority("platform:user:list"))))
            .andExpect(status().isOk());
    }

    @Test
    void platformUserStatus_reachesCurrentApplicationWithoutLegacyAuthority() throws Exception {
        mockMvc.perform(patch("/platform/users/9/status").with(csrf()).contentType(MediaType.APPLICATION_JSON)
            .content("{\"status\":\"DISABLED\"}").with(user("platform-editor")))
            .andExpect(status().isNoContent());
        Mockito.verify(platformUserManagementService).updateStatus(9L,"DISABLED");
    }

    @Test
    void platformUserRolesGet_realController_usesIndependentApplicationRead() throws Exception {
        when(platformUserManagementService.getRoles(9L)).thenReturn(java.util.List.of());

        mockMvc.perform(get("/platform/users/9/roles")
                .accept(MediaType.APPLICATION_JSON)
                .with(user("platform-reader").authorities(new SimpleGrantedAuthority("platform:user:list"))))
            .andExpect(status().isOk());
    }

    @Test
    void platformUserRolesPatch_reachesFinalApplicationAuthorization() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/platform/users/9/roles").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"addRoleIds\":[1],\"removeRoleIds\":[]}")
                .with(user("platform-editor")))
            .andExpect(status().isNoContent());
        Mockito.verify(platformUserManagementService).changeRoles(9L,
            new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(1L),List.of()));
    }

    @Test
    void platformRoleOptions_finalApplicationDenialIsNotOverriddenByLegacyAuthority() throws Exception {
        when(platformRoleLookupService.findOptions(null,200)).thenThrow(new org.springframework.security.access.AccessDeniedException("Current catalog authority required"));
        mockMvc.perform(get("/platform/roles/options").accept(MediaType.APPLICATION_JSON)
            .with(user("platform-editor").authorities(new SimpleGrantedAuthority("platform:user:edit"))))
            .andExpect(status().isForbidden());
        Mockito.verify(platformRoleLookupService).findOptions(null, 200);
    }

    @Test
    void platformUsers_realController_deny_shouldReturn403_whenFinalApplicationDenies() throws Exception {
        when(platformUserManagementService.list(Mockito.any(),Mockito.any(),Mockito.any(),Mockito.any())).thenThrow(new org.springframework.security.access.AccessDeniedException("current read denied"));

        mockMvc.perform(get("/platform/users")
                .accept(MediaType.APPLICATION_JSON)
                .with(user("tenant-admin").authorities(new SimpleGrantedAuthority("system:user:list"))))
            .andExpect(status().isForbidden());
        Mockito.verify(platformUserManagementService).list(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any());
    }

    @Test
    void roleMutationWithoutCsrfIsRejectedBeforeApplication() throws Exception {
        mockMvc.perform(patch("/platform/users/9/roles")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"addRoleIds\":[1],\"removeRoleIds\":[]}")
                .with(user("platform-editor")))
            .andExpect(status().isForbidden());
        Mockito.verifyNoInteractions(platformUserManagementService);
    }

    @Test
    void roleMutationPreservesFinalApplicationDenial() throws Exception {
        var delta = new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleDelta(List.of(1L), List.of());
        Mockito.doThrow(new org.springframework.security.access.AccessDeniedException("current role source required"))
            .when(platformUserManagementService).changeRoles(9L, delta);
        mockMvc.perform(patch("/platform/users/9/roles").with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"addRoleIds\":[1],\"removeRoleIds\":[]}")
                .with(user("platform-editor").authorities(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))))
            .andExpect(status().isForbidden());
        Mockito.verify(platformUserManagementService).changeRoles(9L, delta);
    }

    @Test
    void platformScopeWithTenantIdentityIsRejectedBeforeApplication() throws Exception {
        TenantContext.setActiveTenantId(1L);
        mockMvc.perform(get("/platform/users")
                .with(user("platform-admin").authorities(new SimpleGrantedAuthority(REQUIRED_AUTH))))
            .andExpect(status().isForbidden());
        Mockito.verifyNoInteractions(platformUserManagementService);
    }

    @Test
    void platformScopeWithScopeIdIsRejectedBeforeApplication() throws Exception {
        TenantContext.setActiveScopeId(1L);
        mockMvc.perform(get("/platform/users").with(user("platform-admin")))
            .andExpect(status().isForbidden());
        Mockito.verifyNoInteractions(platformUserManagementService);
    }

    @Test
    void anonymousRequestIsRejectedBeforeApplication() throws Exception {
        mockMvc.perform(get("/platform/users"))
            .andExpect(status().isForbidden());
        Mockito.verifyNoInteractions(platformUserManagementService);
    }

    @Test
    void platformUsers_realController_deny_shouldReturn403_whenTenantScope() throws Exception {
        TenantContext.setActiveTenantId(7L);
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_TENANT);

        mockMvc.perform(get("/platform/users")
                .accept(MediaType.APPLICATION_JSON)
                .with(user("platform-admin").authorities(new SimpleGrantedAuthority(REQUIRED_AUTH))))
            .andExpect(status().isForbidden());
        Mockito.verifyNoInteractions(platformUserManagementService);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder batchDeleteRequest() {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/platform/users/batch-delete")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"commandId\":\"67e414f1-6998-40fe-89d7-841ce2b1a8b4\",\"targets\":[{\"userId\":9,\"expectedRevision\":\"1\"}]}");
    }

    @Test void batchDeletePlatformAdmissionReachesFinalApplication() throws Exception {
        mockMvc.perform(batchDeleteRequest().with(csrf()).with(user("operator")))
            .andExpect(status().isNoContent());
        Mockito.verify(platformUserManagementService).batchDelete(new com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserBatchDeleteCommand(
            java.util.UUID.fromString("67e414f1-6998-40fe-89d7-841ce2b1a8b4"), List.of(
                new com.tiny.platform.infrastructure.auth.user.dto.PlatformUserManagementDtos.PlatformUserDeleteTarget(9L,"1"))));
    }

    @Test void batchDeleteTenantAndAnonymousCannotReachApplication() throws Exception {
        mockMvc.perform(batchDeleteRequest().with(csrf())).andExpect(status().isForbidden());
        TenantContext.setActiveScopeType("TENANT"); TenantContext.setActiveTenantId(7L); TenantContext.setActiveScopeId(7L);
        mockMvc.perform(batchDeleteRequest().with(csrf()).with(user("tenant-admin").roles("SUPER_ADMIN")))
            .andExpect(status().isForbidden());
        Mockito.verifyNoInteractions(platformUserManagementService);
    }

    @Test void batchDeleteRequiresCsrfAndPreservesFinalPbacDenial() throws Exception {
        mockMvc.perform(batchDeleteRequest().with(user("operator"))).andExpect(status().isForbidden());
        Mockito.verifyNoInteractions(platformUserManagementService);
        Mockito.doThrow(new org.springframework.security.access.AccessDeniedException("Current delete source required"))
            .when(platformUserManagementService).batchDelete(Mockito.any());
        mockMvc.perform(batchDeleteRequest().with(csrf()).with(user("operator").roles("SUPER_ADMIN")))
            .andExpect(status().isForbidden());
        Mockito.verify(platformUserManagementService).batchDelete(Mockito.any());
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = {
        org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration.class,
        org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration.class,
        org.springframework.boot.liquibase.autoconfigure.LiquibaseAutoConfiguration.class,
        org.camunda.bpm.spring.boot.starter.CamundaBpmAutoConfiguration.class,
        org.camunda.bpm.spring.boot.starter.rest.CamundaBpmRestJerseyAutoConfiguration.class,
        com.tiny.platform.infrastructure.idempotent.starter.autoconfigure.IdempotentAutoConfiguration.class
    })
    @EnableMethodSecurity(prePostEnabled = true)
    @Import(TestConfig.class)
    static class TestApp {}

    static class TestConfig {
        @Bean
        public PlatformUserManagementController platformUserManagementController(
            PlatformUserManagementService platformUserManagementService
        ) {
            return new PlatformUserManagementController(platformUserManagementService);
        }

        @Bean
        public PlatformRoleLookupController platformRoleLookupController(
            PlatformRoleLookupService platformRoleLookupService
        ) {
            return new PlatformRoleLookupController(platformRoleLookupService, org.mockito.Mockito.mock(com.tiny.platform.infrastructure.auth.role.service.PlatformRoleApplicationCandidates.class));
        }

        @Bean
        public PlatformUserManagementService platformUserManagementService() {
            return Mockito.mock(PlatformUserManagementService.class);
        }

        @Bean
        public PlatformRoleLookupService platformRoleLookupService() {
            return Mockito.mock(PlatformRoleLookupService.class);
        }

        @Bean
        public SecurityFilterChain securityFilterChain(
            org.springframework.security.config.annotation.web.builders.HttpSecurity http
        ) throws Exception {
            http.authorizeHttpRequests(registry -> registry
                .anyRequest()
                .access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD));

            return http.build();
        }
    }
}
