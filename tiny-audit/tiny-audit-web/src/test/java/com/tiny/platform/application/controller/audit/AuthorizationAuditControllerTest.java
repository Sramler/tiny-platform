package com.tiny.platform.application.controller.audit;

import com.tiny.platform.infrastructure.auth.audit.service.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditQueries.*;
import java.util.*;
import java.util.function.Function;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

class AuthorizationAuditControllerTest {
    // Adapter-only status mapping; the host MySQL/HTTP fixture separately exercises production advice.
    @org.springframework.web.bind.annotation.RestControllerAdvice
    static class TestAdvice {
        @org.springframework.web.bind.annotation.ExceptionHandler(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class)
        org.springframework.http.ResponseEntity<Void> invalid(){return org.springframework.http.ResponseEntity.badRequest().build();}
        @org.springframework.web.bind.annotation.ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
        org.springframework.http.ResponseEntity<Void> denied(){return org.springframework.http.ResponseEntity.status(403).build();}
    }
    private AuthorizationAuditQueries queries;
    private MockMvc mvc;
    @BeforeEach void setup(){
        queries=mock(AuthorizationAuditQueries.class);
        mvc=MockMvcBuilders.standaloneSetup(new AuthorizationAuditController(queries,mock(AuthorizationAuditRetention.class)),new PlatformAuthorizationAuditController(queries,mock(AuthorizationAuditRetention.class)))
            .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
            .setControllerAdvice(new TestAdvice()).build();
    }
    @Test void routesPassCodeOwnedDomainAndTypedFilters() throws Exception {
        when(queries.list(any(),any(),anyInt(),anyInt())).thenReturn(new Result(List.of(),0,0,20));
        mvc.perform(get("/platform/audit/authorization").param("tenantId","21").param("requirementGroup","1").param("eventType","fixture")).andExpect(status().isOk());
        var query=org.mockito.ArgumentCaptor.forClass(AuthorizationAuditQuery.class);verify(queries).list(eq(Domain.PLATFORM),query.capture(),eq(0),eq(20));
        assertEquals(21L,query.getValue().tenantId());assertEquals(1,query.getValue().requirementGroup());assertEquals("FIXTURE",query.getValue().eventType());
        mvc.perform(get("/sys/audit/authorization")).andExpect(status().isOk());verify(queries).list(eq(Domain.TENANT),any(),eq(0),eq(20));
    }
    @Test void unsupportedOrderingRejectedBeforeQuery() throws Exception {
        mvc.perform(get("/sys/audit/authorization").param("sort","eventType,asc")).andExpect(status().isBadRequest());verifyNoInteractions(queries);
    }
    @Test void summaryAndConvenienceQueriesRemainIndependentCurrentCalls() throws Exception {
        when(queries.summary(any(),any())).thenReturn(new AuthorizationAuditSummary(15,1,2,3,4,5,List.of()));
        when(queries.byEvent(any(),any(),anyInt(),anyInt())).thenReturn(new Result(List.of(),0,0,20));when(queries.byUser(any(),anyLong())).thenReturn(List.of());
        mvc.perform(get("/platform/audit/authorization/summary")).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalCount").value(15))
            .andExpect(jsonPath("$.decisionAllowCount").value(1))
            .andExpect(jsonPath("$.decisionDenyCount").value(2))
            .andExpect(jsonPath("$.sourceRejectedCount").value(3))
            .andExpect(jsonPath("$.mutationSuccessCount").value(4))
            .andExpect(jsonPath("$.otherCount").value(5))
            .andExpect(jsonPath("$.successCount").doesNotExist())
            .andExpect(jsonPath("$.deniedCount").doesNotExist());
        mvc.perform(get("/platform/audit/authorization/by-event-type").param("eventType","FIXTURE")).andExpect(status().isOk());
        mvc.perform(get("/platform/audit/authorization/by-user/10")).andExpect(status().isOk());
        verify(queries).summary(eq(Domain.PLATFORM),any());verify(queries).byEvent(Domain.PLATFORM,"FIXTURE",0,20);verify(queries).byUser(Domain.PLATFORM,10);
    }
    @Test void currentDenialAndBudgetFailurePropagateWithoutResponse() throws Exception {
        when(queries.list(any(),any(),anyInt(),anyInt())).thenThrow(new org.springframework.security.access.AccessDeniedException("Current source revoked"));
        mvc.perform(get("/platform/audit/authorization")).andExpect(status().isForbidden());
        when(queries.summary(any(),any())).thenThrow(new BudgetExceeded("Narrow filters"));
        mvc.perform(get("/platform/audit/authorization/summary")).andExpect(status().isBadRequest());
    }
    @Test void exportBuildsSynchronousEscapedBytesInsideAuthorizedCallback() throws Exception {
        doAnswer(invocation->{Function<List<Entry>,byte[]> response=invocation.getArgument(4);return response.apply(List.of(
            new Entry(1L,null,"=FORMULA",7L,null,"PLATFORM",null,null,"audit",null,"{}","SUCCESS",null,null,java.time.LocalDateTime.of(2026,1,1,0,0))));})
            .when(queries).export(eq(Domain.PLATFORM),any(),eq("incident"),eq("ticket"),any());
        var result=mvc.perform(get("/platform/audit/authorization/export").param("reason","incident").param("ticketId","ticket"))
            .andExpect(status().isOk()).andExpect(request().asyncNotStarted()).andReturn();
        String csv=result.getResponse().getContentAsString(StandardCharsets.UTF_8);assertTrue(csv.contains("'="));assertTrue(csv.startsWith("\uFEFF"));
    }
    @Test void csvBytesAreBoundedBeforeAnyResponseCanEscape() {
        var entry=new Entry(1L,null,"FIXTURE",7L,null,"PLATFORM",null,null,"audit",null,"x".repeat(17*1024*1024),"SUCCESS",null,null,null);
        assertThrows(BudgetExceeded.class,()->AuditCsvExportSupport.authorizationBytes(List.of(entry)));
    }
}
