package com.tiny.platform.application.controller.role;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.tenant.TenantContextContract;
import com.tiny.platform.infrastructure.auth.org.repository.UserUnitRepository;
import com.tiny.platform.infrastructure.auth.resource.domain.ApiEndpointEntry;
import com.tiny.platform.infrastructure.auth.resource.repository.ApiEndpointEntryRepository;
import com.tiny.platform.infrastructure.auth.resource.repository.ApiEndpointPermissionRequirementRepository;
import com.tiny.platform.infrastructure.auth.resource.repository.CarrierPermissionRequirementRow;
import com.tiny.platform.infrastructure.auth.resource.repository.UiActionEntryRepository;
import com.tiny.platform.infrastructure.auth.role.repository.RoleRepository;
import com.tiny.platform.infrastructure.auth.role.service.EffectiveRoleResolutionService;
import com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.PlatformRoleAssignmentRequestResponseDto;
import com.tiny.platform.infrastructure.auth.role.service.PlatformRoleAssignmentRequestService;
import com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository;
import com.tiny.platform.infrastructure.menu.repository.MenuEntryRepository;
import com.tiny.platform.infrastructure.menu.repository.MenuPermissionRequirementRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    classes = PlatformRoleAssignmentRequestApiEndpointGuardRealControllerIntegrationTest.TestApp.class
)
@AutoConfigureMockMvc
@ActiveProfiles("rbac-test")
class PlatformRoleAssignmentRequestApiEndpointGuardRealControllerIntegrationTest {

    private static final long REQUIRED_PERMISSION_ID = 96101L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApiEndpointEntryRepository apiEndpointEntryRepository;

    @Autowired
    private ApiEndpointPermissionRequirementRepository apiEndpointPermissionRequirementRepository;

    @Autowired
    private PlatformRoleAssignmentRequestService platformRoleAssignmentRequestService;

    @BeforeEach
    void setUp() {
        TenantContext.setActiveTenantId(null);
        TenantContext.setActiveScopeId(null);
        TenantContext.setActiveScopeType(TenantContextContract.SCOPE_TYPE_PLATFORM);
        TenantContext.setTenantSource(TenantContext.SOURCE_UNKNOWN);
        when(platformRoleAssignmentRequestService.list(org.mockito.ArgumentMatchers.isNull(),
            org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.any(Pageable.class)))
            .thenReturn(Page.empty());
        PlatformRoleAssignmentRequestResponseDto dto = new PlatformRoleAssignmentRequestResponseDto(
            1L,
            10L,
            "target-user",
            7L,
            "ROLE_X",
            "X",
            "GRANT",
            "PENDING",
            1L,
            LocalDateTime.now(),
            null,
            null,
            null,
            null,
            null,
            null,
            java.util.Set.of(),
            java.time.Instant.parse("2026-11-10T00:30:00Z")
        );
        when(platformRoleAssignmentRequestService.submit(any())).thenReturn(dto);
        Mockito.doReturn(dto).when(platformRoleAssignmentRequestService).approve(anyLong(), any());
        when(platformRoleAssignmentRequestService.reject(anyLong(), any())).thenReturn(dto);
        doNothing().when(platformRoleAssignmentRequestService).cancel(anyLong());
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void list_realController_isAdmittedToApplicationPep() throws Exception {
        // Service is mocked: admission does not prove authorization; real service is covered by MySQL IT.
        mockMvc.perform(get("/platform/role-assignment-requests").accept(MediaType.APPLICATION_JSON)
            .with(user("a"))).andExpect(status().isOk());
        Mockito.verifyNoInteractions(apiEndpointEntryRepository, apiEndpointPermissionRequirementRepository);
    }

    @Test
    void submit_realController_isAdmittedToApplicationPep() throws Exception {
        // Service is mocked: HTTP admission only.
        mockMvc.perform(post("/platform/role-assignment-requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetUserId\":1,\"roleIds\":[2],\"actionType\":\"GRANT\"}")
                .header("X-Idempotency-Key", "k1")
                .with(user("a").authorities(new SimpleGrantedAuthority("platform:role:approval:submit"))))
            .andExpect(status().isOk());
    }

    @Test
    void approve_realController_isAdmittedToApplicationPep() throws Exception {
        // Mock service: HTTP admission only; actual PBAC is verified in PlatformApprovalPbacExecutionMySqlIT.
        mockMvc.perform(post("/platform/role-assignment-requests/9/approve")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
                .header("X-Idempotency-Key", "k2")
                .with(user("a").authorities(new SimpleGrantedAuthority("platform:role:approval:approve"))))
            .andExpect(status().isOk())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.requestedEndTime").value("2026-11-10T00:30:00Z"));
    }

    @Test
    void reject_realController_isAdmittedToApplicationPep() throws Exception {
        // Mock service: HTTP admission only; actual PBAC is verified in PlatformApprovalPbacExecutionMySqlIT.
        mockMvc.perform(post("/platform/role-assignment-requests/9/reject")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
                .header("X-Idempotency-Key", "k3")
                .with(user("a").authorities(new SimpleGrantedAuthority("platform:role:approval:reject"))))
            .andExpect(status().isOk());
    }

    @Test
    void approve_admittedRequestReturnsForbiddenWhenDelegationIsDenied() throws Exception {
        var decision = new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision(
            com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.DENY,
            "NO_COMPLETE_AUTHORIZATION", java.util.Set.of(), java.util.Set.of(), java.util.Set.of());
        when(platformRoleAssignmentRequestService.approve(anyLong(), any())).thenThrow(
            new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected(decision));
        mockMvc.perform(post("/platform/role-assignment-requests/9/approve")
                .contentType(MediaType.APPLICATION_JSON).content("{}")
                .header("X-Idempotency-Key", "denied-delegation")
                .with(user("a").authorities(new SimpleGrantedAuthority("platform:role:approval:approve"))))
            .andExpect(status().isForbidden())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                .jsonPath("$.reason").value("NO_COMPLETE_AUTHORIZATION"));
    }

    @Test
    void cancel_realController_isAdmittedToApplicationPep() throws Exception {
        // Mock service: HTTP admission only; actual PBAC is verified in PlatformApprovalPbacExecutionMySqlIT.
        mockMvc.perform(post("/platform/role-assignment-requests/9/cancel")
                .header("X-Idempotency-Key", "k4")
                .with(user("a").authorities(new SimpleGrantedAuthority("platform:role:approval:cancel"))))
            .andExpect(status().isNoContent());
    }

    @Test void finiteProposalAcceptsExplicitOffsetAndPassesSameInstantToPrecheckAndSubmission() throws Exception {
        String payload="{\"targetUserId\":1,\"roleIds\":[2],\"actionType\":\"GRANT\",\"requestedEndTime\":\"2026-11-10T08:30:00+08:00\"}";
        for(String suffix:List.of("/precheck","")) {
            mockMvc.perform(post("/platform/role-assignment-requests"+suffix).contentType(MediaType.APPLICATION_JSON)
                .content(payload).with(user("expiry-actor"))).andExpect(suffix.isEmpty()?status().isOk():status().isNoContent());
        }
        var end=java.time.Instant.parse("2026-11-10T00:30:00Z");
        Mockito.verify(platformRoleAssignmentRequestService).precheckBatch(1L,List.of(2L),"GRANT",null,null,end,null);
        Mockito.verify(platformRoleAssignmentRequestService).submitBatch(1L,List.of(2L),"GRANT",null,null,end,null);
    }

    @Test void missingOffsetAndApprovalDeadlineReplacementAreRejectedAtHttpContract() throws Exception {
        mockMvc.perform(post("/platform/role-assignment-requests").contentType(MediaType.APPLICATION_JSON)
            .content("{\"targetUserId\":1,\"roleIds\":[2],\"actionType\":\"GRANT\",\"requestedEndTime\":\"2026-11-10T08:30:00\"}")
            .with(user("expiry-actor"))).andExpect(status().isBadRequest());
        mockMvc.perform(post("/platform/role-assignment-requests/9/approve").contentType(MediaType.APPLICATION_JSON)
            .content("{\"comment\":\"ok\",\"requestedEndTime\":\"2026-11-10T08:30:00Z\"}")
            .with(user("expiry-reviewer"))).andExpect(status().isBadRequest());
    }

    @Test void exactAssignmentIdentitiesRemainStringsAboveJavascriptIntegerPrecision() {
        long large=9007199254740993L;
        var mapper=tools.jackson.databind.json.JsonMapper.builder().build();
        var response=new PlatformRoleAssignmentRequestResponseDto(large,large,"target","平台复核员",large,"R","role","REVOKE","PENDING",2L,
            null,null,null,null,null,null,null,java.util.Set.of(),null,large,large);
        var json=mapper.readTree(mapper.writeValueAsString(response));
        org.junit.jupiter.api.Assertions.assertEquals("平台复核员",json.get("targetDisplayName").asString());
        for (String field : List.of("id", "targetUserId", "roleId")) {
            org.junit.jupiter.api.Assertions.assertTrue(json.get(field).isTextual());
            org.junit.jupiter.api.Assertions.assertEquals(Long.toString(large), json.get(field).asText());
        }
        org.junit.jupiter.api.Assertions.assertTrue(json.get("targetAssignmentId").isTextual());
        org.junit.jupiter.api.Assertions.assertEquals("9007199254740993",json.get("targetAssignmentRevision").asText());
        var option=new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleOptionDto(large,"R","role",null,true,false,"LOW","ONE_STEP",large,large,null,null,"ACTIVE","EXPIRED");
        var candidate=mapper.readTree(mapper.writeValueAsString(option));
        org.junit.jupiter.api.Assertions.assertTrue(candidate.get("roleId").isTextual());
        org.junit.jupiter.api.Assertions.assertEquals(Long.toString(large), candidate.get("roleId").asText());
        org.junit.jupiter.api.Assertions.assertTrue(candidate.get("assignmentId").isTextual());
        org.junit.jupiter.api.Assertions.assertEquals("9007199254740993",candidate.get("assignmentRevision").asText());
        org.junit.jupiter.api.Assertions.assertEquals("EXPIRED",candidate.get("assignmentEffectiveStatus").asText());
    }

    @Test void exactRevocationIdentityIsPassedToBothPrecheckAndSubmission() throws Exception {
        String payload="{\"targetUserId\":1,\"roleIds\":[2],\"actionType\":\"REVOKE\",\"assignmentTargets\":[{\"roleId\":2,\"assignmentId\":\"81\",\"expectedRevision\":\"4\"}]}";
        for(String suffix:List.of("/precheck",""))mockMvc.perform(post("/platform/role-assignment-requests"+suffix).contentType(MediaType.APPLICATION_JSON)
            .content(payload).with(user("actor"))).andExpect(suffix.isEmpty()?status().isOk():status().isNoContent());
        var targets=List.of(new com.tiny.platform.identityaccess.application.dto.role.PlatformRoleAssignmentRequestDtos.AssignmentTarget(2L,"81","4"));
        Mockito.verify(platformRoleAssignmentRequestService).precheckBatch(1L,List.of(2L),"REVOKE",null,null,null,targets);
        Mockito.verify(platformRoleAssignmentRequestService).submitBatch(1L,List.of(2L),"REVOKE",null,null,null,targets);
        mockMvc.perform(post("/platform/role-assignment-requests/9/approve").contentType(MediaType.APPLICATION_JSON)
            .content("{\"targetAssignmentId\":\"82\"}").with(user("reviewer"))).andExpect(status().isBadRequest());
        mockMvc.perform(post("/platform/role-assignment-requests").contentType(MediaType.APPLICATION_JSON)
            .content(payload.replace("\"4\"","\"04\"")).with(user("actor"))).andExpect(status().isBadRequest());
        mockMvc.perform(post("/platform/role-assignment-requests").contentType(MediaType.APPLICATION_JSON)
            .content(payload.replace("\"81\"","81")).with(user("actor"))).andExpect(status().isBadRequest());
        Mockito.clearInvocations(platformRoleAssignmentRequestService);
        for(String suffix:List.of("/precheck",""))mockMvc.perform(post("/platform/role-assignment-requests"+suffix).contentType(MediaType.APPLICATION_JSON)
            .content("{\"targetUserId\":1,\"roleIds\":[2],\"actionType\":\"REVOKE\",\"assignmentTargets\":[null]}")
            .with(user("actor"))).andExpect(status().isBadRequest())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value(40001))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.detail").value("分配来源不能为空"));
        Mockito.verifyNoInteractions(platformRoleAssignmentRequestService);
    }

    private static ApiEndpointEntry endpoint(long id, String uri, String method, String permission) {
        ApiEndpointEntry e = new ApiEndpointEntry();
        e.setId(id);
        e.setTenantId(null);
        e.setResourceLevel("PLATFORM");
        e.setName("platform-role-assignment-requests");
        e.setTitle("platform role assignment requests");
        e.setUri(uri);
        e.setMethod(method);
        e.setPermission(permission);
        e.setRequiredPermissionId(REQUIRED_PERMISSION_ID);
        e.setEnabled(true);
        return e;
    }

    private static CarrierPermissionRequirementRow requirementRow(long carrierId, String permissionCode, boolean permissionEnabled) {
        return requirementRow(carrierId, 0, permissionCode, permissionEnabled);
    }

    private static CarrierPermissionRequirementRow requirementRow(long carrierId, int requirementGroup, String permissionCode,
                                                                  boolean permissionEnabled) {
        return new CarrierPermissionRequirementRow() {
            @Override
            public Long getCarrierId() {
                return carrierId;
            }

            @Override
            public Integer getRequirementGroup() {
                return requirementGroup;
            }

            @Override
            public Integer getSortOrder() {
                return 1;
            }

            @Override
            public String getPermissionCode() {
                return permissionCode;
            }

            @Override
            public Boolean getNegated() {
                return false;
            }

            @Override
            public Boolean getPermissionEnabled() {
                return permissionEnabled;
            }
        };
    }

    @SpringBootConfiguration
    @EnableMethodSecurity(prePostEnabled = true)
    @Import({TestConfig.class,
        com.tiny.platform.accesscontrol.adapter.web.pbac.PbacAuthorizationExceptionHandler.class,
        com.tiny.platform.infrastructure.core.exception.handler.OAuthServerExceptionHandler.class,
        org.springframework.boot.data.autoconfigure.web.DataWebAutoConfiguration.class,
        org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration.class,
        org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration.class})
    static class TestApp {}

    @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
    static class TestConfig {
        @Bean
        public PlatformRoleAssignmentRequestController platformRoleAssignmentRequestController(
            PlatformRoleAssignmentRequestService platformRoleAssignmentRequestService
        ) {
            return new PlatformRoleAssignmentRequestController(platformRoleAssignmentRequestService);
        }

        // This fixture tests HTTP admission and Controller DTO binding, not application persistence/audit.
        // The business service alone is replaced; the real TinyAuthorizationManager remains in the chain.
        @Bean
        public PlatformRoleAssignmentRequestService platformRoleAssignmentRequestService() {
            return Mockito.mock(PlatformRoleAssignmentRequestService.class);
        }


        @Bean
        public ApiEndpointEntryRepository apiEndpointEntryRepository() {
            return Mockito.mock(ApiEndpointEntryRepository.class);
        }

        @Bean
        public ApiEndpointPermissionRequirementRepository apiEndpointPermissionRequirementRepository() {
            return Mockito.mock(ApiEndpointPermissionRequirementRepository.class);
        }




    

        @Bean
        public SecurityFilterChain securityFilterChain(
            org.springframework.security.config.annotation.web.builders.HttpSecurity http
        ) throws Exception {
            http.csrf(csrf -> csrf.disable());
            http.authorizeHttpRequests(registry -> registry
                .requestMatchers(org.springframework.http.HttpMethod.GET, "/platform/role-assignment-requests", "/platform/role-assignment-requests/*")
                .access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD)
                .requestMatchers(org.springframework.http.HttpMethod.POST,
                    "/platform/role-assignment-requests", "/platform/role-assignment-requests/precheck", "/platform/role-assignment-requests/*/approve", "/platform/role-assignment-requests/*/reject",
                    "/platform/role-assignment-requests/*/cancel")
                .access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD)
                .anyRequest().permitAll());

            return http.build();
        }
    }
}
