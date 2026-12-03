package com.tiny.platform.application.controller.user;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantUserQueries;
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
@SpringBootTest(classes=UserControllerApiEndpointGuardRealControllerIntegrationTest.App.class)
@AutoConfigureMockMvc
class UserControllerApiEndpointGuardRealControllerIntegrationTest {
    @SpringBootConfiguration
    @Import({TenantUserQueryController.class,org.springframework.boot.data.autoconfigure.web.DataWebAutoConfiguration.class,
        org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration.class,org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration.class})
    static class App {
        @Bean JdbcTenantUserQueries queries(){return mock(JdbcTenantUserQueries.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));}
        @Bean SecurityFilterChain chain(HttpSecurity http)throws Exception{return http.csrf(csrf->csrf.disable()).authorizeHttpRequests(r->r.anyRequest().access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD)).build();}
    }
    @Autowired MockMvc mvc;@Autowired JdbcTenantUserQueries queries;
    @BeforeEach void before(){reset(queries);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(21L);TenantContext.setActiveScopeId(21L);}
    @AfterEach void after(){TenantContext.clear();}
    @Test void queryUsesFinalPepAndReturnsNoStorePage()throws Exception{
        when(queries.read(any(),any())).thenReturn(org.springframework.data.domain.Page.empty());
        mvc.perform(get("/sys/users").with(user("actor"))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.totalElements").value(0));verify(queries).read(any(),any());
    }
    @Test void oldReadAuthorityDoesNotBypassCurrentPolicy()throws Exception{
        when(queries.read(any(),any())).thenThrow(new org.springframework.security.access.AccessDeniedException("current policy denied"));
        mvc.perform(get("/sys/users").with(user("actor").authorities(()->"system:user:list"))).andExpect(status().isForbidden());verify(queries).read(any(),any());
    }
    @Test void anonymousCannotReachQuery()throws Exception{mvc.perform(get("/sys/users")).andExpect(status().is4xxClientError());verifyNoInteractions(queries);}
    @Test void platformAndAmbiguousTenantAreRejectedBeforeQuery()throws Exception{
        TenantContext.setActiveScopeId(22L);mvc.perform(get("/sys/users").with(user("actor"))).andExpect(status().isForbidden());
        TenantContext.clear();TenantContext.setActiveScopeType("PLATFORM");mvc.perform(get("/sys/users").with(user("actor"))).andExpect(status().isForbidden());verifyNoInteractions(queries);
    }
}
