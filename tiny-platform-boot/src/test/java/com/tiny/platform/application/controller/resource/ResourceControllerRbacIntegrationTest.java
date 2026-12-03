package com.tiny.platform.application.controller.resource;
import com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
@SpringBootTest(classes=ResourceControllerRbacIntegrationTest.App.class) @AutoConfigureMockMvc
class ResourceControllerRbacIntegrationTest {
    @SpringBootConfiguration
    @Import({ResourceControllerRbacTestConfig.class,UiActionController.class,ApiEndpointController.class,UiActionNavigationController.class,
        org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration.class,
        org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration.class})
    static class App {
        @org.springframework.context.annotation.Bean com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration menus(){return mock(com.tiny.platform.infrastructure.menu.pbac.PbacMenuAdministration.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));}
        @org.springframework.context.annotation.Bean com.tiny.platform.infrastructure.auth.resource.pbac.PbacUiActionNavigation projection(){return mock(com.tiny.platform.infrastructure.auth.resource.pbac.PbacUiActionNavigation.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));}
        @org.springframework.context.annotation.Bean PbacCarrierAdministration carriers(){return mock(PbacCarrierAdministration.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));}
    }
    @Autowired com.tiny.platform.infrastructure.auth.resource.pbac.PbacUiActionNavigation projection;
    @Autowired MockMvc mvc;@Autowired PbacCarrierAdministration service;
    @BeforeEach void scope(){reset(service,projection);TenantContext.setActiveTenantId(null);TenantContext.setActiveScopeType("PLATFORM");TenantContext.setActiveScopeId(null);}
    @AfterEach void clear(){TenantContext.clear();}
    @Test void finalPolicyDenialOverridesOldAuthority()throws Exception{
        doThrow(new org.springframework.security.access.AccessDeniedException("denied")).when(service).delete(CarrierKind.API_ENDPOINT,1);
        mvc.perform(delete("/sys/api-endpoints/1").with(user("actor").roles("ADMIN"))).andExpect(status().isForbidden());verify(service).delete(CarrierKind.API_ENDPOINT,1);
    }
    @Test void distinctRoutesNeverDispatchBareIdToOtherKind()throws Exception{
        mvc.perform(delete("/sys/ui-actions/1").with(user("actor"))).andExpect(status().isNoContent());verify(service).delete(CarrierKind.UI_ACTION,1);verifyNoMoreInteractions(service);
    }
    @Test void oldAggregateAndAmbiguousScopeAreDenied()throws Exception{
        mvc.perform(get("/sys/resources/1").with(user("actor"))).andExpect(status().isForbidden());
        TenantContext.setActiveTenantId(21L);mvc.perform(get("/sys/api-endpoints").with(user("actor"))).andExpect(status().isForbidden());verifyNoInteractions(service);
    }
    @Test void definitionCannotSmuggleOwnerOrRequirements()throws Exception{
        mvc.perform(post("/sys/api-endpoints").with(user("actor")).contentType("application/json").content("{\"name\":\"test\",\"title\":\"Test\",\"uri\":\"/fixture\",\"method\":\"GET\",\"enabled\":true,\"tenantId\":21}")).andExpect(status().isBadRequest());verifyNoInteractions(service);
    }
    @Test void definitionCannotOverrideCodeOwnedResourceAttributes()throws Exception{
        mvc.perform(post("/sys/api-endpoints").with(user("actor")).contentType("application/json")
            .content("{\"name\":\"test\",\"title\":\"Test\",\"uri\":\"/fixture\",\"method\":\"GET\",\"enabled\":true,\"httpResource\":{\"credentialAdmission\":\"SCOPE_ONLY\"}}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
    @Test void projectionFinalDenialWinsAndOldRuntimeProbesAreAbsent()throws Exception{
        when(projection.read("/fixture")).thenThrow(new org.springframework.security.access.AccessDeniedException("current policy denied"));
        mvc.perform(get("/sys/navigation/ui-actions").param("pagePath","/fixture").with(user("actor"))).andExpect(status().isForbidden());verify(projection).read("/fixture");
        mvc.perform(get("/sys/resources/runtime/ui-actions").param("pagePath","/fixture").with(user("actor"))).andExpect(status().isForbidden());
        mvc.perform(get("/sys/resources/runtime/api-access").with(user("actor"))).andExpect(status().isForbidden());verifyNoMoreInteractions(projection);
    }
    @Test void projectionReturnsNoStorePresentationWithoutBusinessAllowField()throws Exception{
        when(projection.read("/fixture")).thenReturn(new com.tiny.platform.infrastructure.auth.resource.pbac.PbacUiActionNavigation.Snapshot(7,null,2,java.time.Instant.parse("2026-10-03T00:00:00Z"),java.util.List.of(new com.tiny.platform.infrastructure.auth.resource.pbac.PbacUiActionNavigation.Item(1,"edit","Edit",true))));
        mvc.perform(get("/sys/navigation/ui-actions").param("pagePath","/fixture").with(user("actor"))).andExpect(status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control","no-store")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.items[0].actionKey").value("edit")).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.allowed").doesNotExist());
    }
}
