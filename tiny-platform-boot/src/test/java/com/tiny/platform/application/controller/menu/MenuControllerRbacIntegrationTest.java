package com.tiny.platform.application.controller.menu;
import com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration;
import com.tiny.platform.application.controller.menu.runtime.MenuRuntimeTreeService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
@SpringBootTest(classes=MenuControllerRbacIntegrationTest.App.class)
@AutoConfigureMockMvc
@ActiveProfiles("rbac-test")
class MenuControllerRbacIntegrationTest {
    @SpringBootConfiguration
    @Import({MenuControllerRbacTestConfig.class,MenuController.class,
        org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration.class,
        org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration.class})
    static class App {
        @org.springframework.context.annotation.Bean
        com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration menuAdministration() {
            return org.mockito.Mockito.mock(com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration.class,
                org.mockito.Mockito.withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        }
}
    @Autowired MockMvc mvc;
    @Autowired PbacMenuAdministration service;
    @MockitoBean MenuRuntimeTreeService runtime;
    @BeforeEach void scope(){reset(service);TenantContext.setActiveTenantId(null);TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveScopeId(null);}
    @AfterEach void clear(){TenantContext.clear();}
    @Test void oldAuthorityCannotOverrideFinalPolicyDenial() throws Exception {
        doThrow(new org.springframework.security.access.AccessDeniedException("policy denied")).when(service).delete(1);
        mvc.perform(delete("/sys/menus/1").with(user("actor").authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("system:menu:delete"))))
            .andExpect(status().isForbidden());verify(service).delete(1);
    }
    @Test void ambiguousScopeIsRejectedBeforeFinalService() throws Exception {
        TenantContext.setActiveTenantId(21L);
        mvc.perform(get("/sys/menus").with(user("actor"))).andExpect(status().isForbidden());verifyNoInteractions(service);
    }
    @Test void sortAcceptsExplicitJsonAndRejectsLegacyQueryWrite() throws Exception {
        mvc.perform(put("/sys/menus/1/sort").with(user("actor")).contentType("application/json").content("{\"sort\":8}")).andExpect(status().isNoContent());
        verify(service).sort(eq(1L),any());clearInvocations(service);
        mvc.perform(put("/sys/menus/1/sort?sort=9").with(user("actor"))).andExpect(status().isBadRequest());verifyNoInteractions(service);
    }
    @Test void batchRejectsLegacyArrayWithoutInvokingPep() throws Exception {
        mvc.perform(post("/sys/menus/batch/delete").with(user("actor")).contentType("application/json").content("[1,2]")).andExpect(status().isBadRequest());verifyNoInteractions(service);
    }
}
