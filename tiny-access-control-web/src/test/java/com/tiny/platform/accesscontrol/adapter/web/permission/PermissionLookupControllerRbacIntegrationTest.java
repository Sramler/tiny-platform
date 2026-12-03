package com.tiny.platform.accesscontrol.adapter.web.permission;


import com.tiny.platform.accesscontrol.application.service.PermissionLookupService;
import com.tiny.platform.accesscontrol.application.dto.PermissionOptionDto;
import com.tiny.platform.accesscontrol.domain.model.ApiEndpointRequirementDecision;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = WebEnvironment.MOCK, classes = PermissionLookupControllerRbacIntegrationTest.RbacTestApp.class)
@AutoConfigureMockMvc
@ActiveProfiles("rbac-test")
class PermissionLookupControllerRbacIntegrationTest {

    @SpringBootConfiguration
    @EnableWebSecurity
    @EnableMethodSecurity
    @Import({
        PermissionLookupController.class,
        HttpMessageConvertersAutoConfiguration.class,
        WebMvcAutoConfiguration.class
    })
    static class RbacTestApp {

        @Bean
        SecurityFilterChain testSecurityFilterChain(HttpSecurity http) throws Exception {
            http.csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(authorize -> authorize
                    .requestMatchers(request -> com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PermissionRead").resolve(request).isPresent())
                    .access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("PermissionRead"))
                    .anyRequest().denyAll());

            return http.build();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PermissionLookupService permissionLookupService;

@BeforeEach
    void setUp() {
        com.tiny.platform.core.oauth.tenant.TenantContext.clear();
        com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType("PLATFORM");
        when(permissionLookupService.findPermissionOptions("menu", 10))
            .thenReturn(List.of(new PermissionOptionDto(7001L, "system:menu:list", "菜单读取")));
    }

    @org.junit.jupiter.api.AfterEach void clearScope(){com.tiny.platform.core.oauth.tenant.TenantContext.clear();}

    @Nested
    @DisplayName("READ ACCESS")
    class ReadAccess {

        @Test
        void options_allowMenuReadAuthority() throws Exception {
            mockMvc.perform(get("/sys/permissions/options")
                    .param("keyword", "menu")
                    .param("limit", "10")
                    .accept(MediaType.APPLICATION_JSON)
                    .with(user("menu-reader").authorities(new SimpleGrantedAuthority("system:menu:list"))))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("""
                    [{"id":7001,"permissionCode":"system:menu:list","permissionName":"菜单读取"}]
                    """));
        }

        @Test
        void options_allowResourceReadAuthority() throws Exception {
            mockMvc.perform(get("/sys/permissions/options")
                    .param("keyword", "menu")
                    .param("limit", "10")
                    .accept(MediaType.APPLICATION_JSON)
                    .with(user("resource-reader").authorities(new SimpleGrantedAuthority("system:resource:list"))))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
        }

        @Test
        void options_propagateFinalQueryDenial() throws Exception {
            org.mockito.Mockito.doThrow(new org.springframework.security.access.AccessDeniedException("current policy denied")).when(permissionLookupService).findPermissionOptions("menu",10);
            mockMvc.perform(get("/sys/permissions/options")
                    .param("keyword", "menu")
                    .param("limit", "10")
                    .with(user("plain-user").authorities(new SimpleGrantedAuthority("ROLE_USER"))))
                .andExpect(status().isForbidden());
        }

        @Test
        @WithAnonymousUser
        void options_denyAnonymous() throws Exception {
            mockMvc.perform(get("/sys/permissions/options")
                    .param("keyword", "menu")
                    .param("limit", "10"))
                .andExpect(status().is4xxClientError());
        }
    }
}
