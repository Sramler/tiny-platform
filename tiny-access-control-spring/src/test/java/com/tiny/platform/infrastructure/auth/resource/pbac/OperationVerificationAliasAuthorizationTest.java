package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.adapter.web.dto.HttpResourceView;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class OperationVerificationAliasAuthorizationTest {
    @Test void oneEndpointGrantCannotModifyTheSharedVerificationOfAnUnauthorizedAlias()throws Exception{
        String action="access:permission:view";
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        var authorization=mock(CarrierTransaction.class);
        var context=new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1481,null,com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT,true,"change",null,null,scope,List.of(),Map.of(),Instant.MAX);
        when(authorization.registeredAction(action)).thenReturn(true);
        when(authorization.executionPoints(action)).thenReturn(Set.of("permission.detail"));
        when(authorization.execute(eq(com.tiny.platform.accesscontrol.domain.model.CarrierKind.API_ENDPOINT),eq(true),eq("change"),any())).thenAnswer(invocation->((Function<CarrierTransaction.Context,Object>)invocation.getArgument(3)).apply(context));
        doThrow(new AccessDeniedException("Alias is outside this grant")).when(authorization).authorize(eq(context),eq("change"),eq("2"),anyMap(),anyMap());
        var rows=mock(CarrierRows.class);
        when(rows.row(eq(context),anyLong())).thenAnswer(invocation->Map.of("id",invocation.getArgument(1).toString(),"method","GET","uri","/alias"+invocation.getArgument(1)));
        var ownership=new CarrierHttpBindingOwnership(){
            public void requireBusinessBinding(String method,String uri,String owner){}
            public HttpResourceView describe(String method,String uri,String owner){
                var operation=new HttpResourceView.OperationAttributes("REGISTERED","permission.detail",action,"permission",List.of(),"DIRECT_ENTRY_ONLY");
                return new HttpResourceView("REGISTERED","test","PLATFORM",null,"permission.detail","{id}","SCOPE_ONLY",true,List.of(new HttpResourceView.Variant("test",method,uri,"PLATFORM",null,"permission.detail","{id}","SCOPE_ONLY",null,operation)));
            }
        };
        var source=mock(DataSource.class);var audit=mock(PbacCarrierAdministration.MutationAudit.class);
        var service=new PbacCarrierAdministration(source,mock(org.springframework.transaction.PlatformTransactionManager.class),mock(JdbcPolicyReleaseStore.class),new OperationRegistry(List.of()),Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),new ObjectMapper(),entry->{},audit,(tenant,actor,reason)->{},ownership);
        var jdbc=mock(JdbcTemplate.class);
        when(jdbc.query(any(org.springframework.jdbc.core.PreparedStatementCreator.class),org.mockito.ArgumentMatchers.<org.springframework.jdbc.core.RowMapper<Map<String,Object>>>any())).thenReturn(List.of(Map.of("id",1L,"method","GET","uri","/alias1"),Map.of("id",2L,"method","GET","uri","/alias2")));
        for(var entry:Map.of("authorization",authorization,"rows",rows,"jdbc",jdbc).entrySet()){var field=PbacCarrierAdministration.class.getDeclaredField(entry.getKey());field.setAccessible(true);field.set(service,entry.getValue());}
        assertThrows(AccessDeniedException.class,()->service.operationVerification(1,new OperationVerification.Requirement(action,"0",true,Set.of(OperationVerification.Method.PASSWORD),60)));
        verify(authorization).authorize(eq(context),eq("change"),eq("2"),anyMap(),anyMap());
        // Lock-anchor creation is required; no shared verification configuration may be written.
        verify(jdbc,never()).update(contains("operation_verification_policy"),any(Object[].class));
        verifyNoInteractions(audit);
    }
}
