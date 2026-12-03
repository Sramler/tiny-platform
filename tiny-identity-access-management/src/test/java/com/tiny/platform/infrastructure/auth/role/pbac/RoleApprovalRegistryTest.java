package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RoleApprovalRegistryTest {
    @Test void validApprovalReachesItsTransactionGateInsteadOfMalformedDirectory() {
        var executor=mock(JdbcPlatformRoleApprovalExecutor.class,CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(executor,"registry",com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var failure=assertThrows(IllegalStateException.class,()->executor.execute(new PbacExecutionService.Invocation("role-approval.approve","1"),()->null));
        assertEquals("Approval PEP requires an owning writable transaction",failure.getMessage());
    }
    @Test void unrelatedRegisteredPointCannotEnterTheApprovalProtocol() {
        var executor=mock(JdbcPlatformRoleApprovalExecutor.class,CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(executor,"registry",com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        assertThrows(AccessDeniedException.class,()->executor.execute(new PbacExecutionService.Invocation("role.detail","1"),()->null));
    }
    @Test void decisionAuditResolvesTheCurrentConfiguredActionWithoutRebuildingPoints() {
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var audit=mock(AuthorizationAuditService.class);
        var adapter=new PlatformRoleApprovalDecisionAudit(audit,JsonMapper.builder().build(),registry);
        var record=new PbacExecutionService.AuditRecord(new PbacExecutionService.Invocation("role-approval.approve","1"),"3289",
            new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),
            new PolicyModel.Decision(PolicyModel.Outcome.DENY,"fixture-deny",Set.of(),Set.of(),Set.of()),17,Instant.now());
        assertDoesNotThrow(()->adapter.accept(record));
        assertEquals(1,mockingDetails(audit).getInvocations().size());
        assertTrue(java.util.Arrays.asList(mockingDetails(audit).getInvocations().iterator().next().getArguments())
            .contains(registry.requireExecutionPoint("role-approval.approve").action()));
    }
    @Test void mutationAuditUsesCurrentActionAndKeepsBeforeAfterEvidenceInTheCallerTransaction() {
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var audit=mock(AuthorizationAuditService.class);
        var entityManager=mock(jakarta.persistence.EntityManager.class);
        var target=new PlatformRoleApprovalMutationAudit(mock(javax.sql.DataSource.class),entityManager,audit,JsonMapper.builder().build(),registry);
        ReflectionTestUtils.setField(target,"jdbc",mock(org.springframework.jdbc.core.JdbcTemplate.class));
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertEquals("done",target.execute(new PbacExecutionService.Invocation("role-approval.approve","1"),17,1481,1040,1L,"GRANT",()->"done"));
            verify(entityManager,times(2)).flush();
            assertEquals(1,mockingDetails(audit).getInvocations().size());
            assertTrue(java.util.Arrays.asList(mockingDetails(audit).getInvocations().iterator().next().getArguments())
                .contains(registry.requireExecutionPoint("role-approval.approve").action()));
        } finally {org.springframework.transaction.support.TransactionSynchronizationManager.clear();}
    }
}
