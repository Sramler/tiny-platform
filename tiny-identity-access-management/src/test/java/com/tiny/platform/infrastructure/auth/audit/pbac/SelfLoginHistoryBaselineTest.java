package com.tiny.platform.infrastructure.auth.audit.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SelfLoginHistoryBaselineTest {
    static final Instant NOW=Instant.parse("2026-11-01T00:00:00Z");
    @AfterEach void clear(){TenantContext.clear();SecurityContextHolder.clearContext();TransactionSynchronizationManager.clear();}
    @ParameterizedTest @ValueSource(booleans={false,true})
    void accountHistoryDoesNotReadExpiredRoleSourcesAndRemainsSelfScoped(boolean platform){run(platform,false,false);}
    @ParameterizedTest @ValueSource(booleans={false,true})
    void invalidAccountCannotQueryHistory(boolean platform){run(platform,true,false);}
    @ParameterizedTest @ValueSource(booleans={false,true})
    void publishedExplicitDenyIsStillInCompiledQuery(boolean platform){run(platform,false,true);}
    @SuppressWarnings("unchecked")
    void run(boolean platform,boolean rejected,boolean deny){
        String kind=platform?"PLATFORM":"TENANT";Long tenant=platform?null:11L;
        TenantContext.setActiveScopeType(kind);TenantContext.setActiveTenantId(tenant);TenantContext.setActiveScopeId(tenant);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
            new SecurityUser(7L,tenant,"actor",null,List.of(),Set.of(),true,true,true,true,"v1"),null,List.of()));
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var op=registry.requireExecutionPoint("self-authentication-audit.list");var scope=new Scope(platform?ScopeKind.PLATFORM:ScopeKind.TENANT,platform?"platform":"11");
        var self=new Same(new Attribute(Namespace.SUBJECT,"id"),new Attribute(Namespace.RESOURCE,"userId"));
        var baseline=new AccountBaselineSnapshot("SELF_SERVICE",scope.kind(),2,"b".repeat(64),true,List.of(new AccountBaselineSnapshot.Rule(op.action(),op.resourceType(),self)));
        var store=mock(JdbcAccountBaselineStore.class);when(store.read("SELF_SERVICE",scope.kind())).thenReturn(baseline);
        var account=mock(JdbcAccountSelfServiceFence.class);if(rejected)when(account.lock(7,kind,tenant)).thenThrow(new AccessDeniedException("Account unavailable"));else when(account.lock(7,kind,tenant)).thenReturn(NOW.plusSeconds(600));
        var releases=mock(JdbcPolicyReleaseStore.class);when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(17,deny?List.of(new Policy("ban",scope,op.action(),op.resourceType(),Effect.DENY,new Constant(true),Set.of())):List.of(),List.of()));
        var pg=mock(JdbcPlatformRoleGrantFence.class);var tg=mock(JdbcTenantRoleGrantFence.class);
        var named=mock(NamedParameterJdbcTemplate.class);
        when(named.queryForObject(anyString(),anyMap(),eq(Long.class))).thenReturn(0L);
        when(named.query(anyString(),anyMap(),any(RowMapper.class))).thenReturn(List.of());
        var transaction=mock(TransactionTemplate.class);
        when(transaction.execute(any())).thenAnswer(i->{TransactionSynchronizationManager.initSynchronization();TransactionSynchronizationManager.setActualTransactionActive(true);try{return i.<TransactionCallback<Object>>getArgument(0).doInTransaction(new SimpleTransactionStatus());}finally{TransactionSynchronizationManager.clear();}});
        var service=new JdbcAuthenticationAuditQueries(mock(DataSource.class),mock(PlatformTransactionManager.class),releases,registry,Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,Duration.ofMinutes(5),ignored->{},ignored->{});
        for(var e:Map.<String,Object>of("named",named,"transaction",transaction,"baselines",store,"account",account,"platform",pg,"tenant",tg).entrySet())ReflectionTestUtils.setField(service,e.getKey(),e.getValue());
        var risk=mock(TrustedRiskFactsPort.class);when(risk.verifyOperation(any(),any())).thenAnswer(i->i.getArgument(1));
        try(var provider=TrustedRiskFactsPip.bind(risk)){
            if(rejected){assertThrows(AccessDeniedException.class,()->service.currentLoginHistory(0,20));verifyNoInteractions(named);}
            else{
                assertEquals(0,service.currentLoginHistory(0,20).total());
                verify(named).queryForObject(argThat(sql->sql.contains("a.user_id=:selfActor")&&sql.contains("a.event_type='LOGIN'")&&(!platform||sql.contains("a.tenant_id IS NULL"))),org.mockito.ArgumentMatchers.<Map<String,?>>argThat(params->params.get("selfActor").equals(7L)),eq(Long.class));
                var effective=baseline.effectiveRelease(releases.readActiveForExecution(),scope,Set.of(op.action()));
                var pdp=new PolicyDecisionPoint();var grants=baseline.grants(7,scope,Set.of(op.action()),NOW.minusSeconds(1),NOW.plusSeconds(600));
                for(String target:List.of("7","8")){
                    var request=new Request("7",scope,scope,op.action(),op.resourceType(),true,Map.of(new Attribute(Namespace.SUBJECT,"id"),new Text("7"),new Attribute(Namespace.RESOURCE,"userId"),new Text(target)),NOW);
                    assertEquals(deny?Outcome.DENY:target.equals("7")?Outcome.ALLOW:Outcome.NOT_APPLICABLE,pdp.evaluate(request,grants,effective.policies(),effective.platformConstraints(),Set.of()).outcome());
                }
            }
        }
        verifyNoInteractions(pg,tg);
    }
}
