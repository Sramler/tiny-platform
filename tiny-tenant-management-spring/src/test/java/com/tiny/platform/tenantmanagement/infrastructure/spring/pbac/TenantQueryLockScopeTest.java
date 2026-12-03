package com.tiny.platform.tenantmanagement.infrastructure.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.port.PlatformRoleGrantReader;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import com.tiny.platform.tenantmanagement.application.dto.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Public services, current source fixture and real PEP/SQL compiler, with controlled SQL transport. */
class TenantQueryLockScopeTest {
    private static final Instant NOW=Instant.parse("2026-11-09T00:00:00Z");
    @Test void directoryCountDoesNotLockWholeCatalogueOrHaveTenThousandTenantLimit(){
        var f=new Fixture(false);f.run(()->{var result=f.directory().query(new TenantRequestDto(),new com.tiny.platform.tenantmanagement.application.TenantQueryUseCase.PageQuery(0,1,"id",true));assertEquals(25001,result.totalElements());assertEquals(1,result.content().size());});
        assertEquals(1,f.locked.size());assertTrue(f.locked.getFirst().contains("WHERE id=? FOR SHARE"));assertEquals(2,f.audit.size());
    }
    @Test void directoryCurrentObjectDriftRejectsWithoutReturningSnapshot(){
        var f=new Fixture(false);f.changed=true;
        f.run(()->assertEquals(409,assertThrows(ResponseStatusException.class,()->f.directory().findViewById(21L)).getStatusCode().value()));
        assertTrue(f.audit.isEmpty());assertEquals(1,f.tx.rollbacks);
    }
    @Test void summaryAggregatesItsActualTenantContributorsWithoutMaterializingOrCappingRows(){
        var f=new Fixture(true);f.run(()->{var result=f.summary().read(21L);assertEquals(25001,result.totalRoles());assertEquals(10005,result.totalPermissions());assertEquals(30015,result.totalCarriers());});
        assertEquals(14,f.locked.size());
        assertTrue(f.locked.stream().allMatch(sql->sql.endsWith("FOR SHARE")&&!sql.contains("LIMIT")&&sql.contains("?")));
        assertEquals(1,f.audit.size());assertEquals(1,f.tx.commits);
    }
    @Test void summaryStillRejectsTenantOutsideObjectRange(){
        var f=new Fixture(true);f.run(()->assertThrows(PbacExecutionService.AuthorizationRejected.class,()->f.summary().read(22L)));
        assertEquals(1,f.locked.size());verify(f.jdbc,never()).queryForMap(anyString(),any(Object[].class));assertEquals(1,f.tx.rollbacks);
    }
    static final class Tx extends AbstractPlatformTransactionManager{
        int commits,rollbacks;protected Object doGetTransaction(){return new Object();}protected void doBegin(Object o,TransactionDefinition d){}
        protected void doCommit(DefaultTransactionStatus s){commits++;}protected void doRollback(DefaultTransactionStatus s){rollbacks++;}
    }
    static final class Fixture{
        final JdbcTemplate jdbc=mock(JdbcTemplate.class);final NamedParameterJdbcTemplate named=mock(NamedParameterJdbcTemplate.class);
        final Tx tx=new Tx();final List<String> locked=new ArrayList<>();final List<PbacExecutionService.AuditRecord> audit=new ArrayList<>();final Object service;boolean changed;
        @SuppressWarnings("unchecked") Fixture(boolean summary){
            var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();var release=mock(JdbcPolicyReleaseStore.class,withSettings().mockMaker(MockMakers.INLINE));when(release.readActiveForExecution()).thenReturn(new PolicyRelease(17,List.of(),List.of()));
            var sources=mock(JdbcPlatformRoleGrantFence.class,withSettings().mockMaker(MockMakers.INLINE));
            when(sources.execute(eq(7L),anyString(),any())).thenAnswer(call->{
                String action=call.getArgument(1);var codec=new PolicyReleaseCodec();var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
                var condition=new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,summary?"tenantId":"id"),new PolicyModel.Text("21"));
                var grant=new PlatformRoleGrantReader.GrantView(1,2,3,action,NOW.minusSeconds(1),NOW.plusSeconds(60),4,new String(codec.encodeCondition(condition),StandardCharsets.UTF_8),new String(codec.encodeSourceAuthorization(new PolicyModel.SourceAuthorization("source",scope,action,registry.requireAction(action).resourceType(),List.of())),StandardCharsets.UTF_8));
                return call.<Function<JdbcPlatformRoleGrantFence.Sources,Object>>getArgument(2).apply(new JdbcPlatformRoleGrantFence.Sources(List.of(grant),NOW,NOW.plusSeconds(60)));
            });
            service=summary?new JdbcTenantAuthorizationSummary(mock(DataSource.class),tx,release,registry,Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,audit::add):new JdbcTenantDirectory(mock(DataSource.class),tx,release,registry,Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,new ObjectMapper(),audit::add);
            ReflectionTestUtils.setField(service,"jdbc",jdbc);ReflectionTestUtils.setField(service,"sources",sources);if(!summary)ReflectionTestUtils.setField(service,"named",named);
            when(named.queryForObject(anyString(),anyMap(),eq(Long.class))).thenReturn(25001L);
            when(named.queryForList(anyString(),anyMap())).thenReturn(List.of(row(false)));
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(call->{locked.add(call.getArgument(0));return List.of(summary?Map.of("lifecycle_status","ACTIVE"):row(changed));});
            when(jdbc.queryForMap(anyString(),any(Object[].class))).thenAnswer(call->{String sql=call.getArgument(0);locked.add(sql);assertEquals(Long.valueOf(21),call.<Long>getArgument(1));return Map.of("total",25001L,"enabled",10005L);});
            when(jdbc.queryForObject(anyString(),eq(Long.class),any(Object[].class))).thenAnswer(call->{String sql=call.getArgument(0);locked.add(sql);for(int i=2;i<call.getArguments().length;i++)assertEquals(Long.valueOf(21),call.<Long>getArgument(i));return 10005L;});
        }
        Map<String,Object> row(boolean changed){return Map.of("id",21L,"profile_revision",0L,"code","tenant","name",changed?"Changed":"Name","enabled",true,"lifecycle_status","ACTIVE","deleted",false);}
        JdbcTenantDirectory directory(){return (JdbcTenantDirectory)service;}JdbcTenantAuthorizationSummary summary(){return (JdbcTenantAuthorizationSummary)service;}
        void run(Runnable action){TenantContext.clear();TenantContext.setActiveScopeType("PLATFORM");SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(7L,null,"actor",null,List.of(),Set.of(),true,true,true,true,"v1"),null,List.of()));try{action.run();}finally{TenantContext.clear();SecurityContextHolder.clearContext();}}
    }
}
