package com.tiny.platform.infrastructure.workflow.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import com.tiny.platform.workflow.core.BpmnValidationHelper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WorkflowContentSourceRejectionAuditTest {
    private static final long ACTOR=3289L;
    private static final Instant NOW=Instant.parse("2026-11-09T07:00:00Z");
    private static final String XML="<definitions/>";
    private static final OperationRegistry REGISTRY=new OperationRegistry(List.of(operation("validate"),operation("normalize")));
    private static OperationRegistry.Operation operation(String verb) {
        return new OperationRegistry.Operation("workflow:content:"+verb,"workflow-content",Set.of("workflow-content."+verb),new AttributeSchema(Map.of(
            new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),AttributeSchema.Type.TEXT,
            new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"contentSha256"),AttributeSchema.Type.TEXT)));
    }
    private static class Transactions extends AbstractPlatformTransactionManager {
        int rollbacks;
        protected Object doGetTransaction(){return new Object();}
        protected void doBegin(Object tx,TransactionDefinition definition){}
        protected void doCommit(DefaultTransactionStatus status){fail("A rejected request cannot commit");}
        protected void doRollback(DefaultTransactionStatus status){rollbacks++;}
    }
    @AfterEach void clearContext(){SecurityContextHolder.clearContext();TenantContext.clear();}

    @ParameterizedTest
    @CsvSource({"PLATFORM,validate","PLATFORM,normalize","TENANT,validate","TENANT,normalize"})
    void sourceRejectionAuditsTheExactActorScopeAndActionAfterRollback(String scope,String verb) {
        var transaction=new Transactions();var releases=releases();
        var tenantFence=mock(JdbcTenantRoleGrantFence.class);var platformFence=mock(JdbcPlatformRoleGrantFence.class);
        var helper=mock(BpmnValidationHelper.class);var records=new ArrayList<WorkflowContentExecutor.SourceRejection>();
        String action="workflow:content:"+verb;
        RuntimeException rejection="PLATFORM".equals(scope)?new JdbcPlatformRoleGrantFence.SourceRejected("No current platform authority source"):
            new JdbcTenantRoleGrantFence.SourceRejected("No current tenant capability source");
        if("PLATFORM".equals(scope))when(platformFence.execute(eq(ACTOR),eq(action),any())).thenThrow(rejection);
        else when(tenantFence.execute(eq(ACTOR),eq(7L),eq(action),any())).thenThrow(rejection);
        var executor=new WorkflowContentExecutor(transaction,releases,tenantFence,platformFence,REGISTRY,Clock.fixed(NOW,ZoneOffset.UTC),
            record->fail("A source rejection must not invent an object decision"),record->{
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                assertEquals(1,transaction.rollbacks);records.add(record);
            },helper);
        var authentication=actor(scope);
        try(var current=mockStatic(CurrentActorResolver.class)){
            current.when(()->CurrentActorResolver.resolveUserId(authentication)).thenReturn(ACTOR);
            current.when(()->CurrentActorResolver.resolveActiveTenantId(authentication)).thenReturn("PLATFORM".equals(scope)?null:7L);
            var denied=assertThrows(AccessDeniedException.class,()->invoke(executor,verb));
            assertSame(rejection,denied.getCause());
        }
        assertEquals(1,records.size());var record=records.getFirst();
        assertEquals(ACTOR,record.actor());assertEquals(action,record.action());assertEquals(17,record.policyEpoch());
        assertEquals(new PolicyModel.Scope(PolicyModel.ScopeKind.valueOf(scope),"PLATFORM".equals(scope)?"platform":"7"),record.scope());
        assertEquals(NOW,record.occurredAt());assertEquals(rejection.getMessage(),record.sourceReason());
        assertFalse(record.objectDecisionStarted());
        verifyNoInteractions(helper);
    }

    @ParameterizedTest
    @ValueSource(booleans={false,true})
    void sourceExpiryAfterObjectDecisionPreservesItsRealAuditAndDoesNotReturnTheXmlResult(boolean beforeCommit) {
        var transaction=new Transactions();var helper=mock(BpmnValidationHelper.class);
        var validation=new BpmnValidationHelper.BpmnValidationResult();validation.setValid(true);
        when(helper.validateBpmnXml(XML)).thenReturn(validation);
        var platformFence=mock(JdbcPlatformRoleGrantFence.class);
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        var codec=new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec();
        var authorization=new PolicyModel.SourceAuthorization("formal-test-source",scope,"workflow:content:validate","workflow-content",List.of());
        var grant=new com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader.GrantView(1,2,3,"workflow:content:validate",NOW.minusSeconds(10),NOW.plusSeconds(60),4,
            new String(codec.encodeCondition(new PolicyModel.Constant(true)),java.nio.charset.StandardCharsets.UTF_8),
            new String(codec.encodeSourceAuthorization(authorization),java.nio.charset.StandardCharsets.UTF_8));
        var sources=new JdbcPlatformRoleGrantFence.Sources(List.of(grant),NOW,NOW.plusSeconds(60));
        var rejection=new JdbcPlatformRoleGrantFence.SourceRejected("Platform authority expired before commit");
        when(platformFence.execute(eq(ACTOR),eq("workflow:content:validate"),any())).thenAnswer(invocation->{
            java.util.function.Function<JdbcPlatformRoleGrantFence.Sources,Object> operation=invocation.getArgument(2);
            Object result=operation.apply(sources);
            if(!beforeCommit)throw rejection;
            TransactionSynchronizationManager.registerSynchronization(new org.springframework.transaction.support.TransactionSynchronization(){
                @Override public void beforeCommit(boolean readOnly){throw rejection;}
            });
            return result;
        });
        var decisions=new ArrayList<PbacExecutionService.AuditRecord>();
        var sourceEvents=new ArrayList<WorkflowContentExecutor.SourceRejection>();
        var executor=new WorkflowContentExecutor(transaction,releases(),mock(JdbcTenantRoleGrantFence.class),platformFence,REGISTRY,Clock.fixed(NOW,ZoneOffset.UTC),
            decisions::add,event->{
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());assertEquals(1,transaction.rollbacks);sourceEvents.add(event);
            },helper);
        var authentication=actor("PLATFORM");
        try(var current=mockStatic(CurrentActorResolver.class)){
            current.when(()->CurrentActorResolver.resolveUserId(authentication)).thenReturn(ACTOR);
            current.when(()->CurrentActorResolver.resolveActiveTenantId(authentication)).thenReturn(null);
            assertSame(rejection,assertThrows(AccessDeniedException.class,()->executor.validate(XML)).getCause());
        }
        assertEquals(1,decisions.size());assertEquals(PolicyModel.Outcome.ALLOW,decisions.getFirst().decision().outcome());
        assertEquals(1,sourceEvents.size());assertTrue(sourceEvents.getFirst().objectDecisionStarted());
        assertEquals("Platform authority expired before commit",sourceEvents.getFirst().sourceReason());
        verify(helper).validateBpmnXml(XML);
    }

    @Test void sourceAuditFailureCannotExecuteXmlOrBecomeSuccessfulDenialEvidence() {
        var transaction=new Transactions();var helper=mock(BpmnValidationHelper.class);
        var platformFence=mock(JdbcPlatformRoleGrantFence.class);
        when(platformFence.execute(eq(ACTOR),eq("workflow:content:validate"),any()))
            .thenThrow(new JdbcPlatformRoleGrantFence.SourceRejected("No current platform authority source"));
        var failure=new IllegalStateException("audit unavailable");
        var executor=new WorkflowContentExecutor(transaction,releases(),mock(JdbcTenantRoleGrantFence.class),platformFence,REGISTRY,Clock.fixed(NOW,ZoneOffset.UTC),
            record->fail("Source rejection is not an object decision"),record->{
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());throw failure;
            },helper);
        var authentication=actor("PLATFORM");
        try(var current=mockStatic(CurrentActorResolver.class)){
            current.when(()->CurrentActorResolver.resolveUserId(authentication)).thenReturn(ACTOR);
            current.when(()->CurrentActorResolver.resolveActiveTenantId(authentication)).thenReturn(null);
            assertSame(failure,assertThrows(IllegalStateException.class,()->executor.validate(XML)));
        }
        assertEquals(1,transaction.rollbacks);verifyNoInteractions(helper);
    }

    @Test void nonSourceFailureIsNotMisreportedAsAnAuthorizationSourceRejection() {
        var transaction=new Transactions();var helper=mock(BpmnValidationHelper.class);
        var platformFence=mock(JdbcPlatformRoleGrantFence.class);
        var failure=new org.springframework.dao.CannotAcquireLockException("source storage unavailable");
        when(platformFence.execute(eq(ACTOR),eq("workflow:content:validate"),any())).thenThrow(failure);
        var executor=new WorkflowContentExecutor(transaction,releases(),mock(JdbcTenantRoleGrantFence.class),platformFence,REGISTRY,Clock.fixed(NOW,ZoneOffset.UTC),
            record->fail("No object decision occurred"),record->fail("Infrastructure failure is not a source rejection"),helper);
        var authentication=actor("PLATFORM");
        try(var current=mockStatic(CurrentActorResolver.class)){
            current.when(()->CurrentActorResolver.resolveUserId(authentication)).thenReturn(ACTOR);
            current.when(()->CurrentActorResolver.resolveActiveTenantId(authentication)).thenReturn(null);
            assertSame(failure,assertThrows(org.springframework.dao.CannotAcquireLockException.class,()->executor.validate(XML)));
        }
        assertEquals(1,transaction.rollbacks);verifyNoInteractions(helper);
    }

    @Test void productionConfigurationUsesTheExistingDurableSourceReporterAndWorkflowModule() {
        var transaction=new Transactions();var audit=mock(AuthorizationAuditService.class);var mapper=new ObjectMapper();
        var authentication=actor("PLATFORM");
        try(var current=mockStatic(CurrentActorResolver.class);
            var tenantFences=mockConstruction(JdbcTenantRoleGrantFence.class);
            var platformFences=mockConstruction(JdbcPlatformRoleGrantFence.class,(fence,context)->
                when(fence.execute(eq(ACTOR),eq("workflow:content:normalize"),any()))
                    .thenThrow(new JdbcPlatformRoleGrantFence.SourceRejected("No current platform authority source")))){
            current.when(()->CurrentActorResolver.resolveUserId(authentication)).thenReturn(ACTOR);
            current.when(()->CurrentActorResolver.resolveActiveTenantId(authentication)).thenReturn(null);
            var executor=new WorkflowContentPbacConfiguration().workflowContentMutationExecutor(mock(DataSource.class),transaction,releases(),REGISTRY,audit,mapper,"UTC");
            assertThrows(AccessDeniedException.class,()->executor.normalize(XML));
            var detail=ArgumentCaptor.forClass(String.class);
            verify(audit).logSourcePreconditionRejection(eq(ACTOR),isNull(),eq("workflow-content"),eq("workflow:content:normalize"),detail.capture());
            var event=mapper.readTree(detail.getValue());
            assertEquals(ACTOR,event.path("actor").asLong());assertEquals(17,event.path("policyEpoch").asLong());
            assertEquals("PLATFORM",event.path("scope").path("kind").asText());
            assertFalse(event.path("objectDecisionStarted").asBoolean());
            assertFalse(event.has("decision"));assertFalse(event.has("grantIds"));assertFalse(event.has("policyIds"));assertFalse(event.has("executionPoint"));
            verifyNoMoreInteractions(audit);assertEquals(1,transaction.rollbacks);
        }
    }

    private static JdbcPolicyReleaseStore releases(){
        var releases=mock(JdbcPolicyReleaseStore.class);
        when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(17,List.of(),List.of()));return releases;
    }
    private static Authentication actor(String scope){
        var authentication=UsernamePasswordAuthenticationToken.authenticated("reviewer","unused",List.of());
        SecurityContextHolder.getContext().setAuthentication(authentication);TenantContext.setActiveScopeType(scope);
        if("TENANT".equals(scope)){TenantContext.setActiveTenantId(7L);TenantContext.setActiveScopeId(7L);}
        return authentication;
    }
    private static void invoke(WorkflowContentExecutor executor,String verb){if("validate".equals(verb))executor.validate(XML);else executor.normalize(XML);}
}
