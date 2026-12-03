package com.tiny.platform.numbering.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.authorization.contracts.NumberingOperationContracts;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.lang.reflect.*;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Calls the public application entries. No authority must stop before business JDBC or mutation. */
class NumberingEntryDispatchTest {
    record Entry(Class<?> service, String method, String point, Object[] arguments) {}
    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> entries() {
        var result=new ArrayList<org.junit.jupiter.params.provider.Arguments>();
        Class<?> rule=PbacNumberingRuleAdministration.class;
        add(result,rule,"listRules","numbering.rule.list",0,20);
        add(result,rule,"listVersions","numbering.rule.versions","review-rule");
        add(result,rule,"listAudits","numbering.audit.list","review-rule",null,20,0L);
        add(result,rule,"getStructuredVersion","numbering.rule.structured","review-rule",1);
        for(var pair:Map.ofEntries(Map.entry("saveDraft","save"),Map.entry("saveStructuredDraft","save-structured"),
                Map.entry("updateStructuredDraft","update-structured"),Map.entry("copyVersionToDraft","copy"),
                Map.entry("preview","preview"),Map.entry("previewDetailed","detailed-preview"),
                Map.entry("publish","publish"),Map.entry("schedulePublication","schedule"),
                Map.entry("deleteDraft","delete"),Map.entry("retire","retire")).entrySet())
            addCommand(result,rule,pair.getKey(),"numbering.rule."+pair.getValue());
        Class<?> allocation=PbacNumberingAllocationCommands.class;
        for(var pair:Map.of("registerManualAndBind","manual","release","release","voidNumber","void","replace","replace").entrySet())
            addCommand(result,allocation,pair.getKey(),"numbering.allocation."+pair.getValue());
        Class<?> flow=PbacNumberingBusinessFlowOperations.class;
        addCommand(result,flow,"registerExternalNumber","numbering.flow.external.register");
        addCommand(result,flow,"link","numbering.flow.relation.link");
        add(result,flow,"externalNumbers","numbering.flow.external.list","order","123");
        add(result,flow,"relations","numbering.flow.relation.list","order","123");
        Class<?> governance=PbacNumberingGovernanceOperations.class;
        add(result,governance,"currentQuota","numbering.governance.quota.read");
        add(result,governance,"currentTemplateDiff","numbering.governance.template.diff");
        addCommand(result,governance,"deriveMissingTemplateRules","numbering.governance.template.derive");
        Class<?> regulatory=PbacNumberingRegulatoryOperations.class;
        for(var pair:Map.of("post","post","requestAction","request","approveAction","approve","rejectAction","reject").entrySet())
            addCommand(result,regulatory,pair.getKey(),"numbering.regulatory."+pair.getValue());
        add(result,regulatory,"entries","numbering.regulatory.list","book","2026",20);
        Class<?> ledger=PbacNumberingLedgerQueries.class;
        add(result,ledger,"listAllocations","numbering.ledger.list",null,null,null,null,null,null,null,20,0L);
        add(result,ledger,"listHistory","numbering.ledger.history",1L);
        add(result,ledger,"listSequenceStates","numbering.ledger.sequences",null,20,0L);
        add(result,ledger,"exportAllocations","numbering.ledger.export",null,null,null,null,null,null,null);
        return result.stream();
    }
    static void add(List<org.junit.jupiter.params.provider.Arguments> result,Class<?> service,String method,String point,Object... args) {
        var entry=new Entry(service,method,point,args);
        result.add(org.junit.jupiter.params.provider.Arguments.of(entry,false));
        if(service==PbacNumberingRuleAdministration.class)result.add(org.junit.jupiter.params.provider.Arguments.of(entry,true));
    }
    static void addCommand(List<org.junit.jupiter.params.provider.Arguments> result,Class<?> service,String method,String point) {
        Method target=Arrays.stream(service.getMethods()).filter(m->m.getName().equals(method)).findFirst().orElseThrow();
        add(result,service,method,point,command(target.getParameterTypes()[0]));
    }
    static Object command(Class<?> type) {
        return mock(type,withSettings().mockMaker(org.mockito.MockMakers.INLINE).defaultAnswer(invocation->{
            Class<?> returns=invocation.getMethod().getReturnType();
            if(returns==String.class)return "review-rule";
            if(returns==int.class||returns==Integer.class)return 1;
            if(returns==long.class||returns==Long.class)return 1L;
            if(Map.class.isAssignableFrom(returns))return Map.of();
            if(returns.isEnum())return returns.getEnumConstants()[0];
            if(returns.isRecord())return command(returns);
            return org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation);
        }));
    }
    @AfterEach void clear(){TenantContext.clear();SecurityContextHolder.clearContext();TransactionSynchronizationManager.clear();}

    @ParameterizedTest(name="{0} platform={1}") @MethodSource("entries")
    void publicEntryRejectsMissingCurrentSourceBeforeBusinessRead(Entry entry,boolean platform) throws Exception {
        Long tenant=platform?null:11L;
        TenantContext.setActiveScopeType(platform?"PLATFORM":"TENANT");
        TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeId(tenant);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
            new SecurityUser(7L,tenant,"actor",null,List.of(),Set.of(),true,true,true,true,"v1"),null,List.of()));
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        String action=registry.requireExecutionPoint(entry.point()).action();
        assertEquals(List.of(Set.of(action)),OperationContracts.entryChecks(new NumberingOperationContracts().modules(),entry.point(),registry).orElseThrow());
        var dataSource=mock(DataSource.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));var manager=mock(PlatformTransactionManager.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        var releases=mock(JdbcPolicyReleaseStore.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(17,List.of(),List.of()));
        var clock=Clock.fixed(Instant.parse("2026-11-09T00:00:00Z"),ZoneOffset.UTC);
        Constructor<?> constructor=entry.service().getConstructors()[0];var arguments=new ArrayList<Object>();
        for(Class<?> type:constructor.getParameterTypes()) {
            if(type==DataSource.class)arguments.add(dataSource);
            else if(type==PlatformTransactionManager.class)arguments.add(manager);
            else if(type==JdbcPolicyReleaseStore.class)arguments.add(releases);
            else if(type==OperationRegistry.class)arguments.add(registry);
            else if(type==Clock.class)arguments.add(clock);
            else if(type==ZoneId.class)arguments.add(ZoneOffset.UTC);
            else if(type==Duration.class)arguments.add(Duration.ofMinutes(5));
            else if(type==ObjectMapper.class)arguments.add(new ObjectMapper());
            else if(type==Consumer.class)arguments.add((Consumer<Object>)ignored->{});
            else arguments.add(mock(type,withSettings().mockMaker(org.mockito.MockMakers.INLINE)));
        }
        Object service=constructor.newInstance(arguments.toArray());
        Object owner=entry.service()==PbacNumberingRuleAdministration.class?ReflectionTestUtils.getField(service,"authorization"):service;
        var tenantFence=mock(JdbcTenantRoleGrantFence.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));var platformFence=mock(JdbcPlatformRoleGrantFence.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        doThrow(new JdbcTenantRoleGrantFence.SourceRejected("No test authority")).when(tenantFence).execute(eq(7L),eq(11L),anyString(),any());
        doThrow(new JdbcPlatformRoleGrantFence.SourceRejected("No test authority")).when(platformFence).execute(eq(7L),anyString(),any());
        ReflectionTestUtils.setField(owner,entry.service()==PbacNumberingRuleAdministration.class?"grants":"sources",tenantFence);
        if(entry.service()==PbacNumberingRuleAdministration.class)ReflectionTestUtils.setField(owner,"platformGrants",platformFence);
        var transaction=mock(TransactionTemplate.class,withSettings().mockMaker(org.mockito.MockMakers.INLINE));
        when(transaction.execute(any())).thenAnswer(invocation->{
            TransactionSynchronizationManager.initSynchronization();TransactionSynchronizationManager.setActualTransactionActive(true);
            try{return invocation.<TransactionCallback<Object>>getArgument(0).doInTransaction(new SimpleTransactionStatus());}
            finally{TransactionSynchronizationManager.clear();}
        });
        ReflectionTestUtils.setField(owner,"transaction",transaction);
        var method=Arrays.stream(entry.service().getMethods()).filter(m->m.getName().equals(entry.method())).findFirst().orElseThrow();
        var failure=assertThrows(InvocationTargetException.class,()->method.invoke(service,entry.arguments()));
        assertInstanceOf(AccessDeniedException.class,failure.getCause());
        if(platform){verify(platformFence).execute(eq(7L),eq(action),any());verifyNoInteractions(tenantFence);}
        else{verify(tenantFence).execute(eq(7L),eq(11L),eq(action),any());verifyNoInteractions(platformFence);}
        verifyNoInteractions(dataSource);
    }
}
