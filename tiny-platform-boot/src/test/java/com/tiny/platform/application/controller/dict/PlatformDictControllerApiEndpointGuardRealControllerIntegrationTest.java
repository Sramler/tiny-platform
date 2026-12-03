package com.tiny.platform.application.controller.dict;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager;

import com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture;
import com.tiny.platform.core.dict.pbac.PbacPlatformDictionaryService;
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
class PlatformDictControllerApiEndpointGuardRealControllerIntegrationTest {
    @AfterEach void clear(){TenantContext.clear();}
    @Test void allNineteenRoutesBindAndPlatformAdmissionRejectsTenantContext(){
        var routes=List.of("GET /platform/dict/types","GET /platform/dict/types/1","GET /platform/dict/types/code/STATUS","POST /platform/dict/types","PUT /platform/dict/types/1","DELETE /platform/dict/types/1","POST /platform/dict/types/batch/delete",
            "GET /platform/dict/items","GET /platform/dict/items/1","GET /platform/dict/items/type/1","GET /platform/dict/items/code/STATUS","GET /platform/dict/items/map/STATUS","GET /platform/dict/items/label/STATUS/A","POST /platform/dict/items","PUT /platform/dict/items/1","DELETE /platform/dict/items/1","POST /platform/dict/items/batch/delete","GET /platform/dict/types/1/overrides","GET /platform/dict/types/1/overrides/2");
        var manager=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("PlatformDictionary");var actor=UsernamePasswordAuthenticationToken.authenticated("fixture",null,List.of());
        for(String route:routes){var parts=route.split(" ");var request=new MockHttpServletRequest(parts[0],parts[1]);var binding=com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PlatformDictionary").resolve(request).orElseThrow();assertNotNull(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("platform-dict.item.batch-delete","platform-dict.item.code","platform-dict.item.create","platform-dict.item.delete","platform-dict.item.detail","platform-dict.item.label","platform-dict.item.list","platform-dict.item.map","platform-dict.item.type","platform-dict.item.update","platform-dict.override.read","platform-dict.override.summary","platform-dict.type.batch-delete","platform-dict.type.code","platform-dict.type.create","platform-dict.type.delete","platform-dict.type.detail","platform-dict.type.list","platform-dict.type.update")),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoint(binding.executionPoint()));
            TenantContext.clear();TenantContext.setActiveScopeType("PLATFORM");assertTrue(manager.authorize(()->actor,new RequestAuthorizationContext(request)).isGranted());
            TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(2L);assertFalse(manager.authorize(()->actor,new RequestAuthorizationContext(request)).isGranted());}
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PlatformDictionary").resolve(new MockHttpServletRequest("PATCH","/platform/dict/types/1")).isEmpty());
        assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("PlatformDictionary").resolve(new MockHttpServletRequest("DELETE","/platform/dict/types/9223372036854775808")).isEmpty());
    }
    @Test void strictHttpCommandsRejectOwnerFieldsAndCreateReturnsOnlyId() throws Exception {
        var service=mock(PbacPlatformDictionaryService.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));when(service.createType(any())).thenReturn(12L);var mvc=MockMvcBuilders.standaloneSetup(new PlatformDictController(service)).build();
        String body="{\"dictCode\":\"STATUS\",\"dictName\":\"Status\",\"enabled\":true,\"sortOrder\":0}";
        mvc.perform(post("/platform/dict/types").contentType("application/json").content(body)).andExpect(status().isCreated()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().json("{\"id\":12}"));
        mvc.perform(post("/platform/dict/types").contentType("application/json").content(body.replace("}",",\"tenantId\":21}"))).andExpect(status().isBadRequest());
        verify(service,times(1)).createType(any());
    }
}
