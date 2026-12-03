package com.tiny.platform.infrastructure.scheduling.controller;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeQueries;
import com.tiny.platform.infrastructure.scheduling.pbac.JdbcSchedulingRuntimeCommands;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.access.AccessDeniedException;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** HTTP admission and final-query denial, using the native managers in an isolated test chain.
 * Full DefaultSecurityFilterChain admission is verified separately by the production-chain gate. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.MOCK,classes=SchedulingControllerRbacIntegrationTest.NativeApp.class)
@AutoConfigureMockMvc @ActiveProfiles("rbac-test")
class SchedulingControllerRbacIntegrationTest {
 @SpringBootConfiguration @Import({SchedulingControllerRbacTestConfig.class,SchedulingController.class,SchedulingRuntimeCommandController.class,
 org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration.class,
 org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration.class}) static class NativeApp{}
 @Autowired MockMvc mvc;
 @MockitoBean SchedulingRuntimeQueries queries;
 @MockitoBean com.tiny.platform.infrastructure.scheduling.pbac.SchedulingRuntimeCommands commands;
 @BeforeEach void scope(){TenantContext.setActiveTenantId(10L);TenantContext.setActiveScopeType("TENANT");TenantContext.setActiveScopeId(10L);}
 @AfterEach void clear(){TenantContext.clear();}
 @Test void mismatchedActiveScopeRejectsBeforeFinalQuery()throws Exception{
  TenantContext.setActiveScopeId(11L);
  mvc.perform(get("/scheduling/execution-log").with(user("7"))).andExpect(status().isForbidden());verifyNoInteractions(queries);
 }
 @Test void platformAdmissionStillExecutesFinalPbacQuery()throws Exception{
  TenantContext.clear();TenantContext.setActiveScopeType("PLATFORM");
  when(queries.instances(any(),eq(0),eq(20))).thenThrow(new AccessDeniedException("native source denied"));
  mvc.perform(get("/scheduling/execution-log").with(user("7").authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("scheduling:*")))).andExpect(status().isForbidden());
  verify(queries).instances(any(),eq(0),eq(20));
 }
 @Test void nativeCommandAdmissionCannotBypassFinalSourceDenial()throws Exception{
  String input="{\"commandId\":\"a303cf8b-a833-4d6d-bb1b-6198040009ab\",\"expectedTaskRevision\":\"0\"}";
  when(commands.execute(eq("task-trigger"),eq(12L),isNull(),isNull(),eq(input))).thenThrow(new AccessDeniedException("native source denied"));
  mvc.perform(post("/scheduling/task/12/trigger").with(user("7").authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("scheduling:*"))).contentType("application/json").content(input)).andExpect(status().isForbidden());
  verify(commands).execute("task-trigger",12L,null,null,input);
 }
 @Test void retiredBareIdControlAliasesStayAbsent()throws Exception{
  mvc.perform(post("/scheduling/chain/12/stop").with(user("7"))).andExpect(status().isNotFound());verifyNoInteractions(commands,queries);
 }
}
