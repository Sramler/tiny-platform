package com.tiny.platform.infrastructure.menu.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.*;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.infrastructure.auth.resource.pbac.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real menu dispatch with controlled ports; independent checks are never replaced by primary authority. */
class MenuConditionalExecutionTest {
    @ParameterizedTest @ValueSource(booleans={false,true})
    void dependencyReadAndChangeBothRejectMissingEndpointList(boolean write) throws Exception {
        var f=new Fixture();f.links=true;f.denyKind=CarrierKind.API_ENDPOINT;
        f.denied(()->{if(write)f.service.dependencies(7,new ApiDependencies.Change("0",true,List.of()));else f.service.dependencies(7);},"Endpoint or UI list denied");
        assertTrue(f.carrierChecks.contains(CarrierKind.API_ENDPOINT));
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void reverseLookupIndependentlyChecksEndpointAndUiOwners(boolean denyUi) throws Exception {
        var f=new Fixture();f.denyKind=denyUi?CarrierKind.UI_ACTION:CarrierKind.API_ENDPOINT;
        f.denied(()->f.service.apiDependents(9),"Endpoint or UI list denied");
        assertTrue(f.carrierChecks.contains(f.denyKind));
    }
    @Test void usageReferenceChangeCannotSkipIndependentTargetPageRead() throws Exception {
        var f=new Fixture();
        var reference=new MenuUsageReferences.Reference(8,9,MenuUsageReferences.Usage.REFERENCE_PICKER);
        when(f.authorization.withAction(any(),eq("carrier"),eq("view"),any())).thenThrow(new AccessDeniedException("Target page read denied"));
        f.denied(()->f.service.usageReferences(7,new MenuUsageReferences.Change("0",List.of(reference))),"Target page read denied");
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void deletingMenusWithRequirementsRequiresIndependentChange(boolean batch) throws Exception {
        var f=new Fixture();f.requirements=true;
        when(f.authorization.withAction(any(),eq("requirement"),eq("change"),any())).thenThrow(new AccessDeniedException("Requirement change denied"));
        f.denied(()->{if(batch)f.service.batchDelete(new MenuCommands.Batch(List.of(7L)));else f.service.delete(7);},"Requirement change denied");
    }
    private static final class Fixture {
        final JdbcTemplate jdbc=mock(JdbcTemplate.class);final MenuTransaction authorization=mock(MenuTransaction.class);
        final Object carrierAuthorization;final List<CarrierKind> carrierChecks=new ArrayList<>();final PbacMenuAdministration service;
        final OperationRegistry registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();boolean links,requirements;CarrierKind denyKind;
        @SuppressWarnings("unchecked") Fixture() throws Exception {
            var source=mock(DataSource.class);var manager=mock(PlatformTransactionManager.class);var release=new PolicyRelease(17,List.of(),List.of());
            when(authorization.execute(eq("carrier"),anyString(),any())).thenAnswer(i->i.<Function<MenuTransaction.Context,Object>>getArgument(2).apply(context(i.getArgument(1))));
            when(authorization.plan(any(),any())).thenReturn(new SqlPolicyQueryCompiler.Plan("TRUE",Map.of(),Instant.MAX));
            carrierAuthorization=mock(Class.forName("com.tiny.platform.infrastructure.auth.resource.pbac.CarrierTransaction"),i->{
                if("joined".equals(i.getMethod().getName())){assertEquals("list",i.getArgument(1));carrierChecks.add(i.getArgument(0));if(i.getArgument(0)==denyKind)throw new AccessDeniedException("Endpoint or UI list denied");}
                return RETURNS_DEFAULTS.answer(i);
            });
            var carriers=new PbacCarrierAdministration(source,manager,mock(JdbcPolicyReleaseStore.class),registry,Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),new ObjectMapper(),a->{},(t,a,k,c,e,b,d)->fail("No carrier writes"),(t,a,r)->fail("No carrier version writes"),new CarrierHttpBindingOwnership(){public void requireBusinessBinding(String m,String u,String s){}public HttpResourceView describe(String m,String u,String s){return new HttpResourceView("UNREGISTERED",null,null,null,null,null,null,false,List.of());}});
            ReflectionTestUtils.setField(carriers,"authorization",carrierAuthorization);ReflectionTestUtils.setField(carriers,"jdbc",jdbc);
            service=new PbacMenuAdministration(source,manager,mock(JdbcPolicyReleaseStore.class),registry,Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),new ObjectMapper(),a->{},(t,a,c,e,b,d)->fail("No menu writes"),(t,a,r)->fail("No menu version writes"),carriers);
            ReflectionTestUtils.setField(service,"authorization",authorization);ReflectionTestUtils.setField(service,"jdbc",jdbc);
            ReflectionTestUtils.setField(service,"pageContents",new MenuPageContentReferences(jdbc));
            var queries=new MenuQueries(source,authorization,new ObjectMapper());var named=mock(NamedParameterJdbcTemplate.class);
            when(named.query(anyString(),anyMap(),any(RowMapper.class))).thenReturn(List.of());when(named.queryForList(anyString(),anyMap())).thenReturn(List.of());
            ReflectionTestUtils.setField(queries,"named",named);ReflectionTestUtils.setField(queries,"jdbc",jdbc);ReflectionTestUtils.setField(service,"queries",queries);
            when(jdbc.queryForList(anyString(),any(Object[].class))).thenAnswer(i->{String sql=i.getArgument(0);
                if(sql.startsWith("SELECT * FROM menu WHERE"))return List.of(Map.ofEntries(Map.entry("id",7L),Map.entry("resource_level","PLATFORM"),Map.entry("type",1),Map.entry("sort",0),Map.entry("enabled",true),Map.entry("show_icon",false),Map.entry("hidden",false),Map.entry("keep_alive",false),Map.entry("path","/fixture")));
                if(sql.startsWith("SELECT permission_id,")&&requirements)return List.of(Map.of("permission_id",1L,"requirement_group",0,"negated",false));
                if(sql.startsWith("SELECT usage_reference_revision"))return List.of(Map.of("usage_reference_revision",0L));
                if(sql.startsWith("SELECT dependency_revision"))return List.of(Map.of("dependency_revision",0L,"dependency_declared",true));
                if(sql.contains("AS usage_kind")&&links)return List.of(Map.of("api_endpoint_id",9L,"usage_kind","REQUIRED","dependency_purpose","LEGACY","authorization_relation","INDEPENDENT_ACTION"));
                return List.of();
            });
        }
        MenuTransaction.Context context(String verb){return new MenuTransaction.Context(1L,null,"carrier",verb,new PolicyRelease(17,List.of(),List.of()),null,new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),List.of(),Map.of(),Instant.MAX,registry);}
        void denied(Runnable command,String message){try{TransactionSynchronizationManager.setActualTransactionActive(true);assertEquals(message,assertThrows(AccessDeniedException.class,command::run).getMessage());verify(jdbc,never()).update(anyString(),any(Object[].class));}finally{TransactionSynchronizationManager.clear();}}
    }
}
