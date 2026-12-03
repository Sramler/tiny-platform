package com.tiny.platform.application.controller.audit;

import com.tiny.platform.infrastructure.auth.audit.service.*;
import com.tiny.platform.core.oauth.service.AuthenticationAuditQuery;
import com.tiny.platform.core.oauth.service.AuthenticationAuditSummary;
import com.tiny.platform.infrastructure.auth.audit.service.AuthenticationAuditQueries.*;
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

class AuthenticationAuditControllerTest {
    // Adapter-only status mapping; the host MySQL/HTTP fixture separately exercises production advice.
    @org.springframework.web.bind.annotation.RestControllerAdvice
    static class TestAdvice {
        @org.springframework.web.bind.annotation.ExceptionHandler(com.tiny.platform.infrastructure.core.exception.exception.BusinessException.class)
        org.springframework.http.ResponseEntity<Void> invalid(){return org.springframework.http.ResponseEntity.badRequest().build();}
        @org.springframework.web.bind.annotation.ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
        org.springframework.http.ResponseEntity<Void> denied(){return org.springframework.http.ResponseEntity.status(403).build();}
    }
    private AuthenticationAuditQueries queries;
    private MockMvc mvc;
    @BeforeEach void setup(){
        queries=mock(AuthenticationAuditQueries.class);
        mvc=MockMvcBuilders.standaloneSetup(new AuthenticationAuditController(queries),new PlatformAuthenticationAuditController(queries))
            .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
            .setControllerAdvice(new TestAdvice()).build();
    }
    @Test void routesPassCodeOwnedDomainAndTypedFilters() throws Exception {
        when(queries.list(any(),any(),anyInt(),anyInt())).thenReturn(new Result(List.of(),0,0,20));
        mvc.perform(get("/platform/audit/authentication").param("tenantId","21").param("userId","7").param("eventType","fixture")).andExpect(status().isOk());
        var query=org.mockito.ArgumentCaptor.forClass(AuthenticationAuditQuery.class);verify(queries).list(eq(Domain.PLATFORM),query.capture(),eq(0),eq(20));
        assertEquals(21L,query.getValue().tenantId());assertEquals(7L,query.getValue().userId());assertEquals("FIXTURE",query.getValue().eventType());
        mvc.perform(get("/sys/audit/authentication")).andExpect(status().isOk());verify(queries).list(eq(Domain.TENANT),any(),eq(0),eq(20));
    }
    @Test void unsupportedOrderingRejectedBeforeQuery() throws Exception {
        mvc.perform(get("/sys/audit/authentication").param("sort","eventType,asc")).andExpect(status().isBadRequest());verifyNoInteractions(queries);
    }
    @Test void summaryUsesTheSameExplicitDomain() throws Exception {
        when(queries.summary(any(),any())).thenReturn(new AuthenticationAuditSummary(0,0,0,0,0,List.of()));
        mvc.perform(get("/platform/audit/authentication/summary")).andExpect(status().isOk());
        verify(queries).summary(eq(Domain.PLATFORM),any());
    }
    @Test void currentDenialAndBudgetFailurePropagateWithoutResponse() throws Exception {
        when(queries.list(any(),any(),anyInt(),anyInt())).thenThrow(new org.springframework.security.access.AccessDeniedException("Current source revoked"));
        mvc.perform(get("/platform/audit/authentication")).andExpect(status().isForbidden());
        when(queries.summary(any(),any())).thenThrow(new BudgetExceeded("Narrow filters"));
        mvc.perform(get("/platform/audit/authentication/summary")).andExpect(status().isBadRequest());
    }
    @Test void exportBuildsSynchronousEscapedBytesInsideAuthorizedCallback() throws Exception {
        doAnswer(invocation->{Function<List<Entry>,byte[]> response=invocation.getArgument(4);return response.apply(List.of(
            new Entry(1L,null,7L,"=FORMULA","LOGIN",true,"LOCAL","PASSWORD",null,null,"digest",null,null,null,java.time.LocalDateTime.of(2026,1,1,0,0))));})
            .when(queries).export(eq(Domain.PLATFORM),any(),eq("incident"),eq("ticket"),any());
        var result=mvc.perform(get("/platform/audit/authentication/export").param("reason","incident").param("ticketId","ticket"))
            .andExpect(status().isOk()).andExpect(request().asyncNotStarted()).andReturn();
        String csv=result.getResponse().getContentAsString(StandardCharsets.UTF_8);assertTrue(csv.contains("'="));assertTrue(csv.startsWith("\uFEFF"));assertTrue(csv.contains("SessionReference"));assertFalse(csv.contains("SessionId"));
    }
    @Test void csvBytesAreBoundedBeforeAnyResponseCanEscape() {
        var entry=new Entry(1L,null,7L,"user","LOGIN",true,"LOCAL","PASSWORD",null,"x".repeat(17*1024*1024),"digest",null,null,null,null);
        assertThrows(BudgetExceeded.class,()->AuditCsvExportSupport.authenticationBytes(List.of(entry)));
    }
}
