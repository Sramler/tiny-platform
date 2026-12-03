package com.tiny.platform.boot.pbac;
import com.tiny.platform.boot.CodeOwnedCarrierHttpBindingOwnership;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.security.access.AccessDeniedException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class BoundedCarrierOwnershipMySqlIT extends PlatformApprovalPbacExecutionMySqlIT {
 static class Handler {
  @GetMapping("/sys/roles/{id}") public void numeric(@PathVariable("id")String id){}
  @GetMapping("/sys/export/tasks/{taskId}") public void uuid(@PathVariable("taskId")String taskId){}
  @GetMapping("/sys/roles/1") public void collision(){}
 }
 private Object field(String n)throws Exception{var f=PlatformApprovalPbacExecutionMySqlIT.class.getDeclaredField(n);f.setAccessible(true);return f.get(this);}
 private PbacCarrierAdministration service(boolean collision)throws Exception{
  var enable=PlatformApprovalPbacExecutionMySqlIT.class.getDeclaredMethod("enableLeafCarriers",boolean.class);enable.setAccessible(true);enable.invoke(this,true);
  var ctx=new GenericApplicationContext();ctx.registerBean("codeOwnedHandler",Handler.class);ctx.refresh();var mappings=new RequestMappingHandlerMapping();mappings.setApplicationContext(ctx);mappings.afterPropertiesSet();var handler=new Handler();
  for(var method:Handler.class.getDeclaredMethods()){
   if(method.getName().equals("collision")&&!collision)continue;
   mappings.registerMapping(RequestMappingInfo.paths(method.getAnnotation(GetMapping.class).value()).methods(RequestMethod.GET).build(),"codeOwnedHandler",method);
  }
  var factory=new org.springframework.beans.factory.support.DefaultListableBeanFactory();factory.registerSingleton("mapping",mappings);
  return new PbacCarrierAdministration((javax.sql.DataSource)field("source"),(org.springframework.transaction.PlatformTransactionManager)field("manager"),
   (com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore)field("policies"),(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry)field("registry"),
   (java.time.Clock)field("clock"),java.time.ZoneOffset.UTC,java.time.Duration.ofMinutes(5),new tools.jackson.databind.ObjectMapper(),a->{},(a,b,c,d,e,f,g)->{},(a,b,c)->{},new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class),com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD,com.tiny.platform.testsupport.OperationConfigurationFixture::load));
 }
 private long count()throws Exception{return((org.springframework.jdbc.core.JdbcTemplate)field("jdbc")).queryForObject("SELECT COUNT(*) FROM api_endpoint",Long.class);}
 @Test void numericStringAndUuidStringUseActualSelectedHandler()throws Exception{
  var commands=service(false);assertTrue(commands.create(CarrierKind.API_ENDPOINT,new CarrierCommands.ApiEndpoint("numeric","numeric","/sys/roles/{id}","GET",true))>0);
  assertTrue(commands.create(CarrierKind.API_ENDPOINT,new CarrierCommands.ApiEndpoint("uuid","uuid","/sys/export/tasks/{taskId}","GET",true))>0);assertEquals(2,count());
 }
 @Test void literalCollisionCannotBorrowStaticHandlerScopeAdmission()throws Exception{
  var commands=service(true);assertThrows(AccessDeniedException.class,()->commands.create(CarrierKind.API_ENDPOINT,new CarrierCommands.ApiEndpoint("collision","collision","/sys/roles/{id}","GET",true)));assertEquals(0,count());
 }
}
