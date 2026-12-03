package com.tiny.platform.tenantmanagement.adapter.web;
import com.tiny.platform.tenantmanagement.application.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringBootTest(classes=TenantControllerApiEndpointGuardRealControllerIntegrationTest.App.class)
@AutoConfigureMockMvc
class TenantControllerApiEndpointGuardRealControllerIntegrationTest {
    @SpringBootConfiguration
    @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
    @Import({TenantController.class,TenantAuthorizationSummaryController.class,TenantLifecycleController.class,TenantProfileController.class,org.springframework.boot.data.autoconfigure.web.DataWebAutoConfiguration.class,org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration.class,org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration.class})
    static class App {
        @Bean TenantProfileCommands profileCommands(){return mock(TenantProfileCommands.class);}
        @Bean TenantLifecycleCommands lifecycleCommands(){return mock(TenantLifecycleCommands.class);}
        @Bean TenantAuthorizationSummaryQuery summary(){return mock(TenantAuthorizationSummaryQuery.class);}
        @Bean TenantQueryUseCase queries(){return mock(TenantQueryUseCase.class);}
        @Bean TenantProvisionSubmission submission(){return mock(TenantProvisionSubmission.class);}
        @Bean TenantBaselineDiff baselineDiff(){return mock(TenantBaselineDiff.class);}
        @Bean SecurityFilterChain chain(HttpSecurity http)throws Exception{return http.csrf(csrf->csrf.disable()).authorizeHttpRequests(r->r.requestMatchers(request->com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.resolve(request).isPresent()).access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD).anyRequest().denyAll()).build();}
    }
    @Autowired TenantProfileCommands profileCommands;
    @Autowired TenantLifecycleCommands lifecycleCommands;
    @Autowired TenantAuthorizationSummaryQuery summary;
    @Autowired MockMvc mvc;@Autowired TenantQueryUseCase queries;
    @BeforeEach void before(){reset(queries,summary,lifecycleCommands,profileCommands);TenantContext.clear();TenantContext.setActiveScopeType("PLATFORM");}
    @AfterEach void after(){TenantContext.clear();}
    @Test void profileRequiresExplicitRevisionAndDeltaWithoutResponseCache()throws Exception{
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/sys/tenants/21").contentType("application/json").content("{\"expectedRevision\":\"0\",\"changes\":{\"name\":\"Updated\"}}").with(user("actor"))).andExpect(status().isNoContent()).andExpect(header().string("Cache-Control","no-store"));
        verify(profileCommands).update(21L,new TenantProfileCommands.Update("0",java.util.Map.of("name","Updated")));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/sys/tenants/21").contentType("application/json").content("{\"name\":\"Old payload\"}").with(user("actor"))).andExpect(status().isBadRequest());
    }
    @Test void editReadUsesProfileAuthorizationAndNeverFallsBackToDirectoryView()throws Exception{
        var view=new com.tiny.platform.tenantmanagement.application.dto.TenantResponseDto();view.setId(21L);view.setProfileRevision(4L);view.setName("Current");
        when(profileCommands.readForEdit(21L)).thenReturn(view);
        mvc.perform(get("/sys/tenants/21/edit").with(user("actor"))).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.name").value("Current"));
        verify(profileCommands).readForEdit(21L);verifyNoInteractions(queries);
        when(profileCommands.readForEdit(21L)).thenThrow(new org.springframework.security.access.AccessDeniedException("update revoked"));
        mvc.perform(get("/sys/tenants/21/edit").with(user("actor"))).andExpect(status().isForbidden());verifyNoInteractions(queries);
    }
    @Test void lifecycleBatchUsesOneCommandAndStrictIdentifierPayload()throws Exception{
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/tenants/batch-delete").contentType("application/json").content("{\"ids\":[\"9007199254740993\",21]}").with(user("actor"))).andExpect(status().isNoContent());verify(lifecycleCommands).deleteBatch(java.util.List.of(9007199254740993L,21L));
        for(String body:java.util.List.of("{\"ids\":[21],\"enabled\":true}","{\"ids\":[21.5]}","{\"ids\":[\"021\"]}"))mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/tenants/batch-delete").contentType("application/json").content(body).with(user("actor"))).andExpect(status().isBadRequest());
    }
    @Test void lifecycleUsesFinalCommandsWithoutCachedResponse()throws Exception{
        for(String command:java.util.List.of("freeze","unfreeze","decommission"))mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/tenants/21/"+command).with(user("actor"))).andExpect(status().isNoContent()).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/sys/tenants/21").with(user("actor"))).andExpect(status().isNoContent());
        for(String command:java.util.List.of("freeze","unfreeze","decommission","delete"))verify(lifecycleCommands).execute(21L,command);
        verifyNoInteractions(queries);
    }
    @Test void oldLifecycleAuthorityCannotBypassFinalPolicy()throws Exception{
        doThrow(new org.springframework.security.access.AccessDeniedException("current policy denied")).when(lifecycleCommands).execute(21L,"freeze");mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/sys/tenants/21/freeze").with(user("actor").authorities(()->"system:tenant:freeze"))).andExpect(status().isForbidden());
        TenantContext.setActiveScopeType("TENANT");mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/sys/tenants/22").with(user("actor"))).andExpect(status().isForbidden());verify(lifecycleCommands,never()).execute(22L,"delete");
    }
    @Test void summaryIsIndependentFinalQueryAndNoStore()throws Exception{
        when(summary.read(21L)).thenReturn(new com.tiny.platform.tenantmanagement.application.dto.TenantPermissionSummaryDto(21L,0,0,0,0,0,0,0,0,0));mvc.perform(get("/sys/tenants/21/permission-summary").with(user("actor"))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));verify(summary).read(21L);verifyNoInteractions(queries);
    }
    @Test void basicReadAuthorityDoesNotBypassSummaryPolicy()throws Exception{
        when(summary.read(21L)).thenThrow(new org.springframework.security.access.AccessDeniedException("summary policy denied"));mvc.perform(get("/sys/tenants/21/permission-summary").with(user("actor").authorities(()->"platform:tenant:view"))).andExpect(status().isForbidden());
    }
    @Test void queryUsesFinalPortAndNoStore()throws Exception{
        when(queries.query(any(),any())).thenReturn(new TenantQueryUseCase.TenantPage(java.util.List.of(),0,0,0,10));
        mvc.perform(get("/sys/tenants").with(user("actor"))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));verify(queries).query(any(),any());
    }
    @Test void oldAuthorityCannotBypassFinalDenial()throws Exception{
        when(queries.findViewById(21L)).thenThrow(new org.springframework.security.access.AccessDeniedException("current policy denied"));mvc.perform(get("/sys/tenants/21").with(user("actor").authorities(()->"system:tenant:view"))).andExpect(status().isForbidden());
    }
    @Test void rejectsForeignAndAmbiguousScopeBeforeQueries()throws Exception{
        TenantContext.setActiveTenantId(21L);mvc.perform(get("/sys/tenants").with(user("actor"))).andExpect(status().isForbidden());
        TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(21L);mvc.perform(get("/sys/tenants/21").with(user("actor"))).andExpect(status().isForbidden());verifyNoInteractions(queries);
    }
    @Test void anonymousCannotQuery()throws Exception{mvc.perform(get("/sys/tenants")).andExpect(status().is4xxClientError());verifyNoInteractions(queries);}
}
