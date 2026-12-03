package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.*;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Executes real public commands; denied independent branches must stop before any association/owner write. */
class CarrierConditionalExecutionTest {
    @ParameterizedTest @ValueSource(booleans={false,true})
    void existingEndpointLinksRequireIndependentListBeforeReadOrReplacement(boolean write) {
        var f=new Fixture(CarrierKind.UI_ACTION);f.links=true;
        when(f.authorization.joined(eq(CarrierKind.API_ENDPOINT),eq("list"),any())).thenThrow(new AccessDeniedException("Independent endpoint list denied"));
        try {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            var error=assertThrows(AccessDeniedException.class,()->{if(write)f.service.dependencies(7,new ApiDependencies.Change("0",true,List.of()));else f.service.dependencies(7);});
            assertEquals("Independent endpoint list denied",error.getMessage());
            verify(f.authorization).authorize(any(),eq(write?"edit":"list"),eq("7"),anyMap(),anyMap());
            verify(f.jdbc,never()).update(anyString(),any(Object[].class));
        }finally{TransactionSynchronizationManager.clear();}
    }
    @ParameterizedTest @CsvSource({"API_ENDPOINT,false","API_ENDPOINT,true","UI_ACTION,false","UI_ACTION,true"})
    void ownerDeleteWithRequirementsCannotSkipIndependentChange(CarrierKind kind,boolean batch) {
        var f=new Fixture(kind);f.requirements=true;
        when(f.authorization.withAction(any(),eq(kind),eq(true),eq("change"),any())).thenThrow(new AccessDeniedException("Independent requirements change denied"));
        try {
            TransactionSynchronizationManager.setActualTransactionActive(true);
            var error=assertThrows(AccessDeniedException.class,()->{if(batch)f.service.delete(kind,new CarrierCommands.Batch(List.of(7L)));else f.service.delete(kind,7);});
            assertEquals("Independent requirements change denied",error.getMessage());
            verify(f.authorization).authorize(any(),eq(batch?"batch-delete":"delete"),eq("7"),anyMap(),anyMap());
            verify(f.jdbc,never()).update(anyString(),any(Object[].class));
        }finally{TransactionSynchronizationManager.clear();}
    }
    private static final class Fixture {
        final JdbcTemplate jdbc=mock(JdbcTemplate.class);final CarrierTransaction authorization=mock(CarrierTransaction.class);final PbacCarrierAdministration service;
        final OperationRegistry registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();boolean links,requirements;
        @SuppressWarnings("unchecked") Fixture(CarrierKind kind) {
            var rows=mock(CarrierRows.class);var current=new HashMap<String,Object>();current.put("id","7");current.put("method","GET");current.put("uri","/fixture");current.put("enabled",true);
            when(rows.row(any(),eq(7L))).thenReturn(current);when(rows.requirements(any(),eq(7L))).thenAnswer(i->requirements?List.of(Map.of("permission_id",1L,"requirement_group",0,"negated",false)):List.of());
            when(authorization.execute(eq(kind),eq(false),anyString(),any())).thenAnswer(i->i.<Function<CarrierTransaction.Context,Object>>getArgument(3).apply(context(kind,i.getArgument(2))));
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(i->{String sql=i.getArgument(0);
                if(sql.startsWith("SELECT dependency_revision"))return List.of(Map.of("dependency_revision",0L,"dependency_declared",true));
                if(sql.contains("AS usage_kind")&&links)return List.of(Map.of("api_endpoint_id",9L,"usage_kind","REQUIRED","dependency_purpose","LEGACY","authorization_relation","INDEPENDENT_ACTION"));
                if(sql.startsWith("SELECT method,uri"))return List.of(Map.of("method","GET","uri","/fixture"));
                return List.of();
            });
            var bindings=new CarrierHttpBindingOwnership(){public void requireBusinessBinding(String m,String u,String s){}public HttpResourceView describe(String m,String u,String s){return new HttpResourceView("UNREGISTERED",null,null,null,null,null,null,false,List.of());}};
            service=new PbacCarrierAdministration(mock(DataSource.class),mock(PlatformTransactionManager.class),mock(JdbcPolicyReleaseStore.class),registry,Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),new ObjectMapper(),a->{},(t,a,k,c,e,b,d)->fail("No mutation audit on denied branch"),(t,a,r)->fail("No version change on denied branch"),bindings);
            ReflectionTestUtils.setField(service,"jdbc",jdbc);ReflectionTestUtils.setField(service,"authorization",authorization);ReflectionTestUtils.setField(service,"rows",rows);
        }
        CarrierTransaction.Context context(CarrierKind kind,String verb){return new CarrierTransaction.Context(registry,1L,null,kind,false,verb,new PolicyRelease(17,List.of(),List.of()),null,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),List.of(),Map.of(),Instant.MAX);}
    }
}
