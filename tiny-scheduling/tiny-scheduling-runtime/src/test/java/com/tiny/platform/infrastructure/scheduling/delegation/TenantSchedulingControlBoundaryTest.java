package com.tiny.platform.infrastructure.scheduling.delegation;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real control-row resolver and final PEP with JDBC responses isolated from any database. */
class TenantSchedulingControlBoundaryTest {
 @ParameterizedTest @ValueSource(strings={"chain.execute","chain.retry","chain.stop","node.pause","node.resume","node.retry","node.trigger"})
 void tenantExecutionRejectsWrongScopeObjectAndCurrentRevocation(String suffix) {
  var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();var point="tenant.scheduling."+suffix;var operation=registry.requireExecutionPoint(point);
  var now=Instant.parse("2026-11-05T00:00:00Z");boolean graph=suffix.equals("chain.execute"),run=suffix.startsWith("chain.");
  String resource=graph?"version:9":run?"control-run:9":"control-instance:9";
  try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
   if(call.getMethod().getName().equals("queryForList")) {
    var args=call.getArguments();assertEquals(11L,args[2]);String query=(String)args[0];
    if(query.contains(" bytes FROM "))return List.of(Map.of("bytes",0L));
    return List.of(Map.of("id",9L,"chain_id",2L,"chain_version_id",3L,"created_by",7L,"status","RUNNING","command_revision",1L,"revision",1L));
   }
   return RETURNS_DEFAULTS.answer(call);
  }))) {
   var resolver=spy(new SchedulingInstanceResourceResolver(mock(DataSource.class),registry));
   TransactionSynchronizationManager.setActualTransactionActive(true);
   try {
    // Published graph expansion has its own integration suite; isolate that loader for execute only.
    var actual=graph?new SchedulingInstanceResourceResolver.Actual(9,11L,"1","a".repeat(64),Map.of(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),new PolicyModel.Text("9"))):resolver.control(9,11L,run);
    if(graph)doReturn(actual).when(resolver).graphDefinition(9,11L);
    var binding=new DelegationAuthority.Binding(7,"TENANT",11L,operation.action(),operation.resourceType(),resource,actual.revision(),actual.hash());
    var resolved=resolver.resolve(binding,DelegationAuthority.Stage.FINAL_COMMIT);
    assertNotNull(resolved);
    var wrongScope=new DelegationAuthority.Binding(7,"PLATFORM",null,operation.action(),operation.resourceType(),resource,actual.revision(),actual.hash());
    assertThrows(org.springframework.security.access.AccessDeniedException.class,()->resolver.resolve(wrongScope,DelegationAuthority.Stage.FINAL_COMMIT));
    var changed=new DelegationAuthority.Binding(7,"TENANT",11L,operation.action(),operation.resourceType(),resource,"2",actual.hash());
    assertThrows(org.springframework.security.access.AccessDeniedException.class,()->resolver.resolve(changed,DelegationAuthority.Stage.FINAL_COMMIT));
    var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"11");
    for(String scenario:List.of("match","other-object","revoked","deny")) {
     var condition=new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id"),new PolicyModel.Text(scenario.equals("other-object")?"10":"9"));
     var grant=new PolicyModel.Grant("g","s","7",scope,operation.action(),operation.resourceType(),condition,now.minusSeconds(1),now.plusSeconds(30));
     var policy=new PolicyModel.Policy("p",scope,operation.action(),operation.resourceType(),scenario.equals("deny")?PolicyModel.Effect.DENY:PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of());
     var bundle=new PolicyBundle(1,List.of(policy),registry,Set.of(),List.of());
     var request=new PolicyModel.Request("7",scope,scope,operation.action(),operation.resourceType(),true,actual.facts(),now);
     var snapshot=new PbacExecutionService.Snapshot(resource,request,scenario.equals("revoked")?List.of():List.of(grant),bundle,1,now,now.plusSeconds(30));
     var invoked=new java.util.concurrent.atomic.AtomicBoolean();
     var pep=new PbacExecutionService(registry,ignored->snapshot,Clock.fixed(now,ZoneOffset.UTC),ignored->{},Map.of());
     org.junit.jupiter.api.function.Executable call=()->pep.execute(new PbacExecutionService.Invocation(point,resource),()->{invoked.set(true);return null;});
     if(scenario.equals("match")){assertDoesNotThrow(call);assertTrue(invoked.get());}else{assertThrows(PbacExecutionService.AuthorizationRejected.class,call);assertFalse(invoked.get());}
    }
   } finally {TransactionSynchronizationManager.clear();}
  }
 }
}
