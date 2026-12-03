package com.tiny.platform.application.controller.dict;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager;

import com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture;
import com.tiny.platform.core.dict.pbac.PbacTenantDictionaryService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** HTTP adapter contract; final object authorization is exercised with MySQL in the business fixture. */
class DictControllerApiEndpointGuardRealControllerIntegrationTest {
    @AfterEach void clear(){TenantContext.clear();}
    @Test void allTwentyThreeRoutesBindAndExactTenantAdmissionIsRequired(){
        var routes=List.of("GET /dict/types","GET /dict/types/1","GET /dict/types/code/STATUS","GET /dict/types/current","POST /dict/types","PUT /dict/types/1","DELETE /dict/types/1","POST /dict/types/batch/delete","GET /dict/items","GET /dict/items/1","GET /dict/items/type/1","GET /dict/items/code/STATUS","GET /dict/items/map/STATUS","GET /dict/items/label/STATUS/A","POST /dict/items","PUT /dict/items/1","DELETE /dict/items/1","POST /dict/items/batch/delete","GET /dict/types/1/overlay-candidates","GET /dict/overlays/1","POST /dict/overlays","PUT /dict/overlays/1","DELETE /dict/overlays/1");
        var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("TenantDictionary");var actor=UsernamePasswordAuthenticationToken.authenticated("fixture",null,List.of());
        for(String route:routes){var parts=route.split(" ");var request=new MockHttpServletRequest(parts[0],parts[1]);var binding=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantDictionary").resolve(request).orElseThrow();assertNotNull(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("tenant-dict.item.batch-delete","tenant-dict.item.code","tenant-dict.item.create","tenant-dict.item.delete","tenant-dict.item.detail","tenant-dict.item.label","tenant-dict.item.list","tenant-dict.item.map","tenant-dict.item.overlay-candidates","tenant-dict.item.overlay-detail","tenant-dict.item.type","tenant-dict.item.update","tenant-dict.overlay.create","tenant-dict.overlay.delete","tenant-dict.overlay.update","tenant-dict.type.batch-delete","tenant-dict.type.code","tenant-dict.type.create","tenant-dict.type.current","tenant-dict.type.delete","tenant-dict.type.detail","tenant-dict.type.list","tenant-dict.type.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoint(binding.executionPoint()));
            TenantContext.clear();TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(2L);TenantContext.setActiveScopeId(2L);assertTrue(manager.authorize(()->actor,new RequestAuthorizationContext(request)).isGranted());
            TenantContext.setActiveScopeId(3L);assertFalse(manager.authorize(()->actor,new RequestAuthorizationContext(request)).isGranted());}
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantDictionary").resolve(new MockHttpServletRequest("PATCH","/dict/types/1")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantDictionary").resolve(new MockHttpServletRequest("DELETE","/dict/types/9223372036854775808")).isEmpty());
    }
    @Test void strictHttpCommandsRejectOwnerFieldsAndCreateReturnsOnlyId() throws Exception {
        var service=mock(PbacTenantDictionaryService.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));when(service.createType(any())).thenReturn(12L);var mvc=MockMvcBuilders.standaloneSetup(new DictController(service)).build();
        String body="{\"dictCode\":\"STATUS\",\"dictName\":\"Status\",\"enabled\":true,\"sortOrder\":0}";
        mvc.perform(post("/dict/types").contentType("application/json").content(body)).andExpect(status().isCreated()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().json("{\"id\":12}"));
        mvc.perform(post("/dict/types").contentType("application/json").content(body.replace("}",",\"tenantId\":21}"))).andExpect(status().isBadRequest());
        verify(service,times(1)).createType(any());
    }
    @Test void overlayCommandCannotChangeBaselineValueOrOwnership() throws Exception {
        var service=mock(PbacTenantDictionaryService.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var mvc=MockMvcBuilders.standaloneSetup(new DictController(service)).build();
        mvc.perform(put("/dict/overlays/1").contentType("application/json").content("{\"label\":\"Own\",\"value\":\"changed\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/dict/overlays").contentType("application/json").content("{\"baselineItemId\":\"1\",\"label\":\"Own\"}")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}
