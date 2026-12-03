package com.tiny.platform.infrastructure.scheduling.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.security.RecentAuthenticationFacts;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
/** Invokes the production viewport fact extraction and PEP. JDBC mutation is separately unproven. */
class SchedulingViewportPepBoundaryTest {
 @ParameterizedTest @ValueSource(booleans={false,true})
 void viewportUsesActualOwnerAndRejectsForeignSourceOrRevocation(boolean platform)throws Exception {
  var now=Instant.parse("2026-11-05T00:00:00Z");var until=now.plusSeconds(30);var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
  String point=(platform?"platform":"tenant")+".scheduling.chain-viewport.update";var operation=registry.requireExecutionPoint(point);
  var scope=new PolicyModel.Scope(platform?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,platform?"platform":"11");
  var audit=new ArrayList<PbacExecutionService.AuditRecord>();
  var command=new JdbcSchedulingChainViewportCommands(mock(AuthenticationFreshnessPolicy.class),mock(DataSource.class),mock(PlatformTransactionManager.class),mock(JdbcPolicyReleaseStore.class),registry,Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC,new ObjectMapper(),audit::add);
  var viewClass=Class.forName(JdbcSchedulingChainViewportCommands.class.getName()+"$View");var viewCtor=viewClass.getDeclaredConstructors()[0];viewCtor.setAccessible(true);
  Object before=viewCtor.newInstance("3",null,"1"),after=viewCtor.newInstance("3","{\"x\":1,\"y\":2,\"scale\":1}","2");
  var sourceCtor=Class.forName(JdbcSchedulingChainViewportCommands.class.getName()+"$Source").getDeclaredConstructors()[0];sourceCtor.setAccessible(true);
  for(String scenario:List.of("match","other-owner","revoked","deny")) {
   var condition=new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedOwnerId"),new PolicyModel.Text(scenario.equals("other-owner")?"8":"7"));
   var grants=scenario.equals("revoked")?List.<PolicyModel.Grant>of():List.of(new PolicyModel.Grant("g","s","7",scope,operation.action(),operation.resourceType(),condition,now.minusSeconds(1),until));
   var policy=new PolicyModel.Policy("p",scope,operation.action(),operation.resourceType(),scenario.equals("deny")?PolicyModel.Effect.DENY:PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of());
   var bundle=new PolicyBundle(1,List.of(policy),registry,Set.of(),List.of());Object source=sourceCtor.newInstance(grants,until);
   org.junit.jupiter.api.function.Executable execute=()->ReflectionTestUtils.invokeMethod(command,"decide",7L,scope,platform,Map.of("id",9L,"chain_id",2L,"chain_revision",1L,"created_by",7L),before,after,source,bundle,new RecentAuthenticationFacts.Evidence(RecentAuthenticationFacts.State.UNKNOWN,null,null),now,until);
   if(scenario.equals("match"))assertDoesNotThrow(execute);else assertThrows(PbacExecutionService.AuthorizationRejected.class,execute);
  }
  assertEquals(4,audit.size());assertEquals(PolicyModel.Outcome.ALLOW,audit.getFirst().decision().outcome());
 }
}
