package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Actual detail/PEP method with a JDBC snapshot/current-read double; no database connection. */
class SchedulingRuntimeDetailCurrentReadTest {
    @ParameterizedTest @ValueSource(booleans={false,true})
    void bodyAndPolicyFactsUseTheSameLockedCurrentObject(boolean instance)throws Exception{
        var f=new Fixture(instance,true);
        @SuppressWarnings("unchecked") var result=(Map<String,Object>)f.detail.invoke(f.service,f.context,instance,null,null,"42");
        assertEquals("current-body",result.get(instance?"result":"metrics"));
        verify(f.named).queryForMap(argThat(sql->sql.contains("a.id=:id")&&sql.endsWith("FOR SHARE")),org.mockito.ArgumentMatchers.<Map<String,?>>argThat(p->"42".equals(p.get("id"))));
        assertEquals(PolicyModel.Outcome.ALLOW,f.records.getFirst().decision().outcome());
    }
    @Test void rejectedCurrentObjectNeverReadsThePrivateBody()throws Exception{
        var f=new Fixture(true,false);
        var error=assertThrows(java.lang.reflect.InvocationTargetException.class,()->f.detail.invoke(f.service,f.context,true,null,null,"42"));
        assertInstanceOf(PbacExecutionService.AuthorizationRejected.class,error.getCause());
        verify(f.named,never()).queryForMap(anyString(),anyMap());
    }
    static final class Fixture {
        final NamedParameterJdbcTemplate named=mock(NamedParameterJdbcTemplate.class);
        final List<PbacExecutionService.AuditRecord> records=new ArrayList<>();
        final JdbcSchedulingRuntimeQueries service;
        final Object context;final java.lang.reflect.Method detail;
        Fixture(boolean instance,boolean allow)throws Exception{
            var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();var now=Instant.parse("2026-11-10T00:00:00Z");
            var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");String verb=instance?"instance:read":"run:read";
            String action=registry.requireExecutionPoint("platform.scheduling."+verb.replace(':','.')).action();
            var release=new PolicyRelease(1,List.of(),List.of());
            var grant=new PolicyModel.Grant("g","s","1481",scope,action,"scheduling-runtime",new PolicyModel.Constant(allow),now.minusSeconds(1),now.plusSeconds(60),new PolicyModel.SourceAuthorization("activation",scope,action,"scheduling-runtime",List.of()));
            service=new JdbcSchedulingRuntimeQueries(AuthenticationFreshnessPolicy.defaults(),mock(DataSource.class),mock(PlatformTransactionManager.class),mock(JdbcPolicyReleaseStore.class),registry,Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC,records::addAll);
            ReflectionTestUtils.setField(service,"named",named);var jdbc=mock(JdbcTemplate.class);ReflectionTestUtils.setField(service,"jdbc",jdbc);
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenReturn(List.of());
            when(named.queryForList(anyString(),anyMap())).thenAnswer(call->{assertTrue(call.<String>getArgument(0).endsWith("FOR SHARE"));return List.of(Map.<String,Object>of("id",42L,"revision",1L,"status","RUNNING","body_bytes",12L));});
            when(named.queryForMap(anyString(),anyMap())).thenAnswer(call->Map.of(instance?"result":"metrics",call.<String>getArgument(0).endsWith("FOR SHARE")?"current-body":"stale-snapshot-body"));
            var type=Arrays.stream(JdbcSchedulingRuntimeQueries.class.getDeclaredClasses()).filter(c->c.getSimpleName().equals("Context")).findFirst().orElseThrow();
            var components=type.getRecordComponents();var constructor=type.getDeclaredConstructor(Arrays.stream(components).map(java.lang.reflect.RecordComponent::getType).toArray(Class<?>[]::new));constructor.setAccessible(true);
            context=constructor.newInstance(Arrays.stream(components).map(c->switch(c.getName()){
                case "actor"->1481L;case "tenant"->null;case "platform"->true;case "scope"->scope;case "verb"->verb;
                case "release"->release;case "bundle"->release.compile(registry,Set.of());case "grants"->List.of(grant);
                case "observed"->now;case "expires"->now.plusSeconds(60);case "facts"->Map.of(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Text("1481"));
                default->throw new AssertionError(c.getName());}).toArray());
            detail=JdbcSchedulingRuntimeQueries.class.getDeclaredMethod("detail",type,boolean.class,String.class,String.class,String.class);detail.setAccessible(true);
        }
    }
}
