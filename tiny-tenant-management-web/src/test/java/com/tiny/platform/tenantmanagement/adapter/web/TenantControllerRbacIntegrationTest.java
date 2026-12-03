package com.tiny.platform.tenantmanagement.adapter.web;
import com.tiny.platform.tenantmanagement.application.*;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.*;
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
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
/** Real controller and native admission; production chain integration is verified separately in Boot. */
@SpringBootTest(classes=TenantControllerRbacIntegrationTest.App.class)
@AutoConfigureMockMvc
class TenantControllerRbacIntegrationTest {
    @SpringBootConfiguration @org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
    @Import({TenantController.class,org.springframework.boot.data.autoconfigure.web.DataWebAutoConfiguration.class,org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration.class,org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration.class})
    static class App {
        @Bean TenantQueryUseCase queries(){return mock(TenantQueryUseCase.class);}
        @Bean TenantProvisionSubmission submission(){return mock(TenantProvisionSubmission.class);}
        @Bean TenantBaselineDiff diff(){return mock(TenantBaselineDiff.class);}
        @Bean SecurityFilterChain chain(HttpSecurity http)throws Exception{return http.csrf(csrf->csrf.disable()).authorizeHttpRequests(r->r.requestMatchers(request->com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.binding("TenantNativeEntry").resolve(request).isPresent()).access(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.authorizer("TenantNativeEntry")).anyRequest().denyAll()).build();}
    }
    @Autowired MockMvc mvc;@Autowired TenantProvisionSubmission submission;@Autowired TenantBaselineDiff baseline;
    @BeforeEach void before(){reset(submission,baseline);TenantContext.clear();TenantContext.setActiveScopeType("PLATFORM");}
    @AfterEach void after(){TenantContext.clear();}
    @Test void commitIsOpaquePendingApproval()throws Exception {when(submission.submit(any())).thenReturn(new TenantProvisionSubmission.Submitted("PENDING_APPROVAL","42","instance-1"));mvc.perform(post("/sys/tenants").with(user("actor")).contentType("application/json").content("{\"expectedDefinitionId\":\"def-1\",\"confirmationId\":\"nonce\"}")).andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("PENDING_APPROVAL")).andExpect(header().string("Cache-Control","no-store"));}
    @Test void unknownCommitFieldsNeverReachSubmission()throws Exception {mvc.perform(post("/sys/tenants").with(user("actor")).contentType("application/json").content("{\"expectedDefinitionId\":\"def-1\",\"confirmationId\":\"nonce\",\"input\":{\"tenantCode\":\"replacement\"}}")).andExpect(status().isBadRequest());verifyNoInteractions(submission);}
    @Test void tenantScopeAndAnonymousCannotSubmit()throws Exception {mvc.perform(post("/sys/tenants").contentType("application/json").content("{}" )).andExpect(status().is4xxClientError());TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveTenantId(3L);TenantContext.setActiveScopeId(3L);mvc.perform(post("/sys/tenants/precheck").with(user("actor")).contentType("application/json").content("{\"expectedDefinitionId\":\"def-1\",\"input\":{}}")).andExpect(status().isForbidden());verifyNoInteractions(submission);}
    @Test void obsoleteInitializeCannotMutate()throws Exception {mvc.perform(post("/sys/tenants/platform-template/initialize").with(user("actor").authorities(()->"system:tenant:template:initialize"))).andExpect(status().isForbidden());verifyNoInteractions(submission,baseline);}
    @Test void basicTenantAuthorityDoesNotBypassDiffPolicy()throws Exception {when(baseline.diff(9)).thenThrow(new org.springframework.security.access.AccessDeniedException("independent baseline policy denied"));mvc.perform(get("/sys/tenants/9/platform-template/diff").with(user("actor").authorities(()->"platform:tenant:view"))).andExpect(status().isForbidden());verify(baseline).diff(9);verifyNoInteractions(submission);}
}
