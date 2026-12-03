package com.tiny.platform.workflow.camunda7.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantFence;
import com.tiny.platform.workflow.api.WorkflowBusinessDomainCommands;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Calls the real server-selected family dispatcher with controlled persistence/source ports. */
class WorkflowConditionalDispatchTest {
    static Stream<Arguments> families() {
        return new com.tiny.platform.authorization.contracts.WorkflowOperationContracts().modules().stream()
            .filter(module->module.id().equals("workflow-business")).flatMap(module->module.operations().stream())
            .flatMap(contract->contract.executionPoints().stream()).filter(point->point.endsWith(".approve")||point.endsWith(".manage"))
            .map(point->{int last=point.lastIndexOf('.');return Arguments.of(point.substring("workflow-business.".length(),last),WorkflowBusinessDomainCommands.Phase.valueOf(point.substring(last+1).toUpperCase(Locale.ROOT)));});
    }
    private static OperationRegistry registry(String family) {
        return new OperationRegistry(Arrays.stream(WorkflowBusinessDomainCommands.Phase.values()).map(phase->new OperationRegistry.Operation(
            "customer:approval:"+phase.name().toLowerCase(Locale.ROOT),"workflow-business-request",Set.of("workflow-business."+family+"."+phase.name().toLowerCase(Locale.ROOT)),new AttributeSchema(Map.of()))).toList());
    }
    @ParameterizedTest @MethodSource("families")
    void everyRegisteredFamilyAndPhaseUsesItsCurrentActionAndStopsBeforeMutation(String family,WorkflowBusinessDomainCommands.Phase phase) {
        var registry=registry(family);var platform=mock(JdbcPlatformRoleGrantFence.class);var proofs=mock(AuthorizationSourceProofReader.class);
        var jdbc=mock(JdbcTemplate.class);var write=new AtomicBoolean();
        when(jdbc.queryForList(startsWith("SELECT KEY_"),any(Object[].class))).thenReturn(List.of(row("KEY_",family,"TENANT_ID_",null)));
        when(jdbc.queryForList(startsWith("SELECT id,scope_type"),any(Object[].class))).thenReturn(List.of(row("id",7L,"scope_type","PLATFORM","tenant_id",null,"request_id","request-7","submitted_input_hash","a".repeat(64),"lock_version",0L,"status","SUBMITTED","submitted_subject_id",2L)));
        String action="customer:approval:"+phase.name().toLowerCase(Locale.ROOT);
        when(platform.execute(eq(1L),eq(action),any())).thenThrow(new JdbcPlatformRoleGrantFence.SourceRejected("Fixture selected family has no source"));
        var authority=new WorkflowScopeAuthority(mock(JdbcTenantRoleGrantFence.class),platform,proofs,Clock.systemUTC(),registry);
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        var error=assertThrows(AccessDeniedException.class,()->authority.business(new WorkflowScopeAuthority.Subject(1,null,scope),"definition-1","instance-1",phase,jdbc,registry,
            new PolicyRelease(17,List.of(),List.of()).compile(registry,Set.of()),17,a->fail("No invented object decision"),()->{write.set(true);return null;}));
        assertInstanceOf(JdbcPlatformRoleGrantFence.SourceRejected.class,error.getCause());assertFalse(write.get());
        verify(platform).execute(eq(1L),eq(action),any());verifyNoInteractions(proofs);verify(jdbc,never()).update(anyString(),any(Object[].class));
    }
    @Test void ordinaryWorkflowDoesNotAcquireUnrelatedGovernanceActions() {
        var registry=registry("known_family");var platform=mock(JdbcPlatformRoleGrantFence.class);var tenant=mock(JdbcTenantRoleGrantFence.class);var proofs=mock(AuthorizationSourceProofReader.class);var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForList(startsWith("SELECT KEY_"),any(Object[].class))).thenReturn(List.of(row("KEY_","ordinary","TENANT_ID_",null)));
        var authority=new WorkflowScopeAuthority(tenant,platform,proofs,Clock.systemUTC(),registry);
        assertEquals("result",authority.business(new WorkflowScopeAuthority.Subject(1,null,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform")),"definition-1","instance-1",WorkflowBusinessDomainCommands.Phase.APPROVE,jdbc,registry,
            new PolicyRelease(17,List.of(),List.of()).compile(registry,Set.of()),17,a->fail(),()->"result"));
        verifyNoInteractions(platform,tenant,proofs);
    }
    @Test void businessFamilyCannotBeSelectedFromAnotherScope() {
        var registry=registry("known_family");var platform=mock(JdbcPlatformRoleGrantFence.class);var tenant=mock(JdbcTenantRoleGrantFence.class);var proofs=mock(AuthorizationSourceProofReader.class);var jdbc=mock(JdbcTemplate.class);
        when(jdbc.queryForList(startsWith("SELECT KEY_"),any(Object[].class))).thenReturn(List.of(row("KEY_","known_family","TENANT_ID_","7")));
        var authority=new WorkflowScopeAuthority(tenant,platform,proofs,Clock.systemUTC(),registry);
        var error=assertThrows(AccessDeniedException.class,()->authority.business(new WorkflowScopeAuthority.Subject(1,7L,new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"7")),"definition-1","instance-1",WorkflowBusinessDomainCommands.Phase.APPROVE,jdbc,registry,
            new PolicyRelease(17,List.of(),List.of()).compile(registry,Set.of()),17,a->fail(),()->fail()));
        assertEquals("Platform business-family scope required",error.getMessage());verifyNoInteractions(platform,tenant,proofs);
    }
    private static Map<String,Object> row(Object... values){var row=new HashMap<String,Object>();for(int i=0;i<values.length;i+=2)row.put((String)values[i],values[i+1]);return row;}
}
