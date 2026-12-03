package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.*;
import com.tiny.platform.accesscontrol.spring.publication.JdbcPolicyPublicationService;
import com.tiny.platform.boot.StandardExtendProbes;
import java.net.*;import java.net.http.*;import java.time.*;import java.util.*;import java.nio.charset.StandardCharsets;
import org.springframework.boot.availability.*;
import org.springframework.boot.web.server.servlet.context.AnnotationConfigServletWebServerApplicationContext;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;
import javax.sql.DataSource;
import static org.junit.jupiter.api.Assertions.*;
/** Real loopback Tomcat /readyz filter + current full master; same machine is not cluster rolling-upgrade proof. */
class PbacReadinessMySqlIT {
 @SuppressWarnings("unchecked")static <T>T field(Object o,String n)throws Exception{var f=o.getClass().getDeclaredField(n);f.setAccessible(true);return (T)f.get(o);}
 static void login(PolicyPublicationPbacMySqlIT f,long id)throws Exception{var m=f.getClass().getDeclaredMethod("login",long.class);m.setAccessible(true);m.invoke(f,id);}
 static String document(PolicyRelease release){return new String(new PolicyReleaseCodec().encode(release),StandardCharsets.UTF_8);}
 static String sha(byte[] data)throws Exception{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));}
 static AnnotationConfigServletWebServerApplicationContext node(JdbcPolicyReleaseStore store){
  var context=new AnnotationConfigServletWebServerApplicationContext();context.getEnvironment().setActiveProfiles("standard-extend");
  context.registerBean("servletWebServerFactory",TomcatServletWebServerFactory.class,()->{var factory=new TomcatServletWebServerFactory(0);try{factory.setAddress(InetAddress.getByName("127.0.0.1"));}catch(Exception e){throw new IllegalStateException(e);}return factory;});
  context.registerBean("probeFallbackServlet",org.springframework.boot.web.servlet.ServletRegistrationBean.class,()->new org.springframework.boot.web.servlet.ServletRegistrationBean<>(new jakarta.servlet.http.HttpServlet(){},"/*"));
  context.registerBean("applicationAvailability",ApplicationAvailabilityBean.class,ApplicationAvailabilityBean::new);
  context.registerBean("pbacPolicyReleaseStore",JdbcPolicyReleaseStore.class,()->store);context.register(StandardExtendProbes.class);context.refresh();
  System.out.println("S14_FILTER_REGISTRATION beans="+Arrays.toString(context.getBeanNamesForType(org.springframework.boot.web.servlet.FilterRegistrationBean.class))+" registered="+context.getServletContext().getFilterRegistrations().keySet());
  AvailabilityChangeEvent.publish(context,ReadinessState.ACCEPTING_TRAFFIC);AvailabilityChangeEvent.publish(context,LivenessState.CORRECT);return context;
 }
 static int get(AnnotationConfigServletWebServerApplicationContext c,String path)throws Exception{
  var result=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+c.getWebServer().getPort()+path)).timeout(Duration.ofSeconds(15)).GET().build(),HttpResponse.BodyHandlers.ofString());
  if(result.headers().firstValue("Cache-Control").isEmpty())throw new AssertionError("Actual probe absent: status="+result.statusCode()+" body="+result.body());
  assertEquals("no-store",result.headers().firstValue("Cache-Control").orElseThrow());return result.statusCode();
 }
 @Test void currentHeadCompatibilityControlsRealHttpReadinessAndConsumerReplay()throws Exception {
  var f=new PolicyPublicationPbacMySqlIT();try{f.setup();DataSource source=field(f,"source");JdbcTemplate jdbc=field(f,"jdbc");Clock clock=field(f,"clock");var emf=(org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean)field(f,"auditFactory");var tm=new org.springframework.orm.jpa.JpaTransactionManager(emf.getObject());
   var current=com.tiny.platform.testsupport.OperationConfigurationFixture.load();var oldOperations=current.operations().stream().map(operation->{if(!operation.action().equals(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.read")).action())))return operation;var attributes=new HashMap<>(operation.attributeSchema().attributes());attributes.remove((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")));return new OperationRegistry.Operation(operation.action(),operation.resourceType(),operation.executionPoints(),new AttributeSchema(attributes));}).toList();var oldDirectory=new OperationRegistry(oldOperations);
   var fullStore=new JdbcPolicyReleaseStore(source,current,Set.of(),tm);var oldStore=new JdbcPolicyReleaseStore(source,oldDirectory,Set.of(),tm);
   var controls=fullStore.readActive().policies();var before=new ArrayList<>(controls);before.add(new PolicyModel.Policy("owned-readiness-business",PolicyPublication.PLATFORM,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.read")).action()),("native-identity"),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
   jdbc.update("UPDATE pbac_policy_head SET epoch=0 WHERE id=1");jdbc.update("DELETE FROM pbac_policy_release");fullStore.bootstrapIsolatedValidation(0,new PolicyRelease(1,before,List.of()),"explicit-owned-readiness-initialization");
   jdbc.execute("CREATE TABLE pbac_readiness_projection(node_code VARCHAR(32),epoch BIGINT,PRIMARY KEY(node_code,epoch))");
   assertEquals(1,oldStore.consumePublications("s14-old",10,(event,release)->jdbc.update("INSERT INTO pbac_readiness_projection VALUES('old',?)",event.epoch())).epoch());
   try(var full=node(fullStore);var old=node(oldStore)){
    assertEquals(200,get(full,"/readyz"));assertEquals(200,get(old,"/readyz"));
    jdbc.update("UPDATE pbac_policy_head SET epoch=0 WHERE id=1");assertEquals(503,get(full,"/readyz"));assertEquals(200,get(full,"/livez"));jdbc.update("UPDATE pbac_policy_head SET epoch=1 WHERE id=1");
    var changed=before.stream().map(p->p.action().equals(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.read")).action()))?new PolicyModel.Policy(p.id(),p.scope(),p.action(),p.resourceType(),p.effect(),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text("7")),p.obligations()):p).toList();
    var prior=(JdbcPolicyPublicationService)field(f,"service");java.util.function.Consumer<PbacExecutionService.AuditRecord> audit=field(prior,"audit");var publisher=new JdbcPolicyPublicationService(new com.tiny.platform.core.oauth.security.NativeOriginalAuthenticationProof(new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCredentialAuthenticationAcceptance(source,clock,ZoneId.of("Asia/Shanghai")),com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults()), new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcAuthorizationSourceProofReader(source,ZoneId.of("Asia/Shanghai")), new com.tiny.platform.accesscontrol.spring.pbac.NativeOriginalAuthenticationRiskProvider(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),new com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcOriginalCredentialTransactionFence(source,clock,ZoneId.of("Asia/Shanghai")),clock), source, tm, fullStore, current, clock, ZoneId.of("Asia/Shanghai"), Duration.ofMinutes(10), audit, new tools.jackson.databind.ObjectMapper());
    login(f,7);var proposal=publisher.propose(1,document(new PolicyRelease(2,changed,List.of())));login(f,8);publisher.approve(proposal.id(),proposal.digest());
    // No notification is delivered. The physical filter and actual consumer must read the new SQL head.
    assertEquals(200,get(full,"/readyz"));assertEquals(503,get(old,"/readyz"));assertEquals(200,get(old,"/livez"));assertThrows(IllegalArgumentException.class,oldStore::readActive);
    assertThrows(IllegalArgumentException.class,()->oldStore.consumePublications("s14-old",10,(event,release)->jdbc.update("INSERT INTO pbac_readiness_projection VALUES('old',?)",event.epoch())));
    assertEquals(1,jdbc.queryForObject("SELECT epoch FROM pbac_policy_consumer WHERE consumer_id='s14-old'",Long.class));
    var notifications=List.of(2L,1L,2L);for(long ignoredHint:notifications){assertEquals(2,fullStore.readActive().epoch());assertEquals(200,get(full,"/readyz"));}
    var batch=fullStore.consumePublications("s14-full",10,(event,release)->jdbc.update("INSERT INTO pbac_readiness_projection VALUES('full',?)",event.epoch()));assertEquals(2,batch.epoch());assertEquals(2,batch.applied());assertEquals(0,fullStore.consumePublications("s14-full",10,(event,release)->fail("Duplicate event applied")).applied());
    var stored=jdbc.queryForObject("SELECT document FROM pbac_policy_release WHERE epoch=2",byte[].class);String digest=sha(stored);
    jdbc.update("UPDATE pbac_policy_release SET digest=? WHERE epoch=2","f".repeat(64));assertEquals(503,get(full,"/readyz"));assertEquals(200,get(full,"/livez"));jdbc.update("UPDATE pbac_policy_release SET digest=? WHERE epoch=2",digest);
    byte[] unknown=new String(stored,StandardCharsets.UTF_8).replace("\"kind\":\"equal\"","\"kind\":\"futureMissingPlugin\"").getBytes(StandardCharsets.UTF_8);jdbc.update("UPDATE pbac_policy_release SET document=?,digest=? WHERE epoch=2",unknown,sha(unknown));assertThrows(tools.jackson.core.JacksonException.class,fullStore::readActive);assertEquals(503,get(full,"/readyz"));assertEquals(200,get(full,"/livez"));jdbc.update("UPDATE pbac_policy_release SET document=?,digest=? WHERE epoch=2",stored,digest);
    jdbc.execute("RENAME TABLE pbac_policy_head TO pbac_readiness_head_fault");try{assertEquals(503,get(full,"/readyz"));assertEquals(200,get(full,"/livez"));}finally{jdbc.execute("RENAME TABLE pbac_readiness_head_fault TO pbac_policy_head");}
    assertEquals(200,get(full,"/readyz"));assertEquals(503,get(old,"/readyz"));System.out.println("S14_REAL_HTTP full200 oldSchema503 headZero503 digest503 unknownPredicate503 realSqlFault503 liveness200 durableConsumerCursorNoAdvance=true lostHintsCurrentHead=true reversedDuplicateHintsNoAuthority=true");
   }
  }finally{f.cleanup();}
 }
 @Test void validatedExecutionReadCannotEscapeTransactionOrSkipCallerSchemaAndDigest()throws Exception {
  var f=new PolicyPublicationPbacMySqlIT();try{f.setup();DataSource source=field(f,"source");JdbcTemplate jdbc=field(f,"jdbc");var emf=(org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean)field(f,"auditFactory");var manager=new org.springframework.orm.jpa.JpaTransactionManager(emf.getObject());
   var current=com.tiny.platform.testsupport.OperationConfigurationFixture.load();var store=new JdbcPolicyReleaseStore(source,current,Set.of(),manager);var transaction=new org.springframework.transaction.support.TransactionTemplate(manager);
   assertThrows(IllegalStateException.class,()->store.readValidatedActiveForExecution(current,Set.of()));
   var held=transaction.execute(status->{var validated=store.readValidatedActiveForExecution(current,Set.of());assertEquals(validated.release().epoch(),validated.bundle().epoch());return validated;});
   assertNotNull(held);assertThrows(IllegalStateException.class,held::bundle);assertThrows(IllegalStateException.class,held::release);
   transaction.executeWithoutResult(status->assertThrows(IllegalStateException.class,held::bundle));
   var readOnly=new org.springframework.transaction.support.TransactionTemplate(manager);readOnly.setReadOnly(true);readOnly.executeWithoutResult(status->assertThrows(IllegalStateException.class,()->store.readValidatedActiveForExecution(current,Set.of())));
   var incompatible=new OperationRegistry(current.operations().stream().filter(operation->!operation.action().equals(PolicyPublication.PROPOSE(com.tiny.platform.testsupport.OperationConfigurationFixture.load()))).toList());
   transaction.executeWithoutResult(status->assertThrows(IllegalArgumentException.class,()->store.readValidatedActiveForExecution(incompatible,Set.of())));
   // A different executor set must be compiled against the caller contract, not silently adopted.
   transaction.executeWithoutResult(status->assertEquals(1,store.readValidatedActiveForExecution(current,Set.of("owned-unused-executor")).bundle().epoch()));
   var foreignSource=new org.springframework.jdbc.datasource.DriverManagerDataSource();var foreign=new JdbcPolicyReleaseStore(foreignSource,current,Set.of());
   transaction.executeWithoutResult(status->assertThrows(IllegalStateException.class,()->foreign.readValidatedActiveForExecution(current,Set.of())));
   var body=jdbc.queryForObject("SELECT document FROM pbac_policy_release WHERE epoch=1",byte[].class);
   jdbc.update("UPDATE pbac_policy_release SET digest=? WHERE epoch=1","f".repeat(64));
   transaction.executeWithoutResult(status->assertThrows(IllegalStateException.class,()->store.readValidatedActiveForExecution(current,Set.of())));
   jdbc.update("UPDATE pbac_policy_release SET digest=? WHERE epoch=1",sha(body));
   var release=new PolicyReleaseCodec().decode(body);var wrongEpoch=new PolicyReleaseCodec().encode(new PolicyRelease(2,release.policies(),release.platformConstraints()));
   jdbc.update("UPDATE pbac_policy_release SET document=?,digest=? WHERE epoch=1",wrongEpoch,sha(wrongEpoch));
   transaction.executeWithoutResult(status->assertThrows(IllegalStateException.class,()->store.readValidatedActiveForExecution(current,Set.of())));
   jdbc.update("UPDATE pbac_policy_release SET document=?,digest=? WHERE epoch=1",body,sha(body));
   var withExecutor=new ArrayList<>(release.policies());withExecutor.add(new PolicyModel.Policy("owned-executor-required",PolicyPublication.PLATFORM,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.read")).action()),("native-identity"),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of("owned-executor")));
   var executorStore=new JdbcPolicyReleaseStore(source,current,Set.of("owned-executor"),manager);executorStore.bootstrapIsolatedValidation(1,new PolicyRelease(2,withExecutor,release.platformConstraints()),"explicit-owned-executor-validation");
   transaction.executeWithoutResult(status->assertThrows(IllegalArgumentException.class,()->executorStore.readValidatedActiveForExecution(current,Set.of())));
  }finally{f.cleanup();}
 }
 @Test void validatedExecutionReadRevalidatesSameActionWithNarrowedAttributeSchema()throws Exception {
  var f=new PolicyPublicationPbacMySqlIT();try{f.setup();DataSource source=field(f,"source");JdbcTemplate jdbc=field(f,"jdbc");var emf=(org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean)field(f,"auditFactory");var manager=new org.springframework.orm.jpa.JpaTransactionManager(emf.getObject());
   var current=com.tiny.platform.testsupport.OperationConfigurationFixture.load();var store=new JdbcPolicyReleaseStore(source,current,Set.of(),manager);
   var policies=new ArrayList<>(store.readActive().policies());policies.add(new PolicyModel.Policy("owned-typed-schema-target",PolicyPublication.PLATFORM,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.read")).action()),("native-identity"),PolicyModel.Effect.ALLOW,new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text("7")),Set.of()));
   store.bootstrapIsolatedValidation(1,new PolicyRelease(2,policies,List.of()),"explicit-owned-same-action-schema-validation");
   var narrowed=new OperationRegistry(current.operations().stream().map(operation->{if(!operation.action().equals(((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.read")).action())))return operation;var attributes=new HashMap<>(operation.attributeSchema().attributes());assertNotNull(attributes.remove((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId"))));return new OperationRegistry.Operation(operation.action(),operation.resourceType(),operation.executionPoints(),new AttributeSchema(attributes));}).toList());
   assertEquals(current.operations().stream().map(OperationRegistry.Operation::action).toList(),narrowed.operations().stream().map(OperationRegistry.Operation::action).toList());
   var transaction=new org.springframework.transaction.support.TransactionTemplate(manager);
   transaction.executeWithoutResult(status->assertEquals(2,store.readValidatedActiveForExecution(current,Set.of()).bundle().epoch()));
   var before=jdbc.queryForObject("SELECT digest FROM pbac_policy_release WHERE epoch=2",String.class);
   transaction.executeWithoutResult(status->assertThrows(IllegalArgumentException.class,()->store.readValidatedActiveForExecution(narrowed,Set.of())));
   assertEquals(2,store.readActive().epoch());assertEquals(before,jdbc.queryForObject("SELECT digest FROM pbac_policy_release WHERE epoch=2",String.class));
  }finally{f.cleanup();}
 }
 public static void main(String[] args)throws Exception{new PbacReadinessMySqlIT().currentHeadCompatibilityControlsRealHttpReadinessAndConsumerReplay();System.out.println("OWNED_S14_READINESS_PASS");}
}
