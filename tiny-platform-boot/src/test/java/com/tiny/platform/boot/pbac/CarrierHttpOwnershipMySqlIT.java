package com.tiny.platform.boot.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements;
import com.tiny.platform.boot.CodeOwnedCarrierHttpBindingOwnership;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.adapter.web.dto.CarrierCommands;
import com.tiny.platform.infrastructure.auth.resource.pbac.PbacCarrierAdministration;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
/** Actual own DB carrier mutation + official current runtime resolvers, separate from formal whole-App chain proof. */
class CarrierHttpOwnershipMySqlIT extends PlatformApprovalPbacExecutionMySqlIT {
 static class ProbeController {
  @GetMapping("/sys/roles") public void roles(){}
  @PostMapping("/sys/users/current/active-scope") public void scope(){}
  @GetMapping("/unknown-business") public void unknown(){}
  @GetMapping("/platform/tenant-baselines") public void baselines(){}
 }
 private Object field(String n)throws Exception{var f=PlatformApprovalPbacExecutionMySqlIT.class.getDeclaredField(n);f.setAccessible(true);return f.get(this);}
 private void invoke(String n,Class<?>[]types,Object...args)throws Exception{var m=PlatformApprovalPbacExecutionMySqlIT.class.getDeclaredMethod(n,types);m.setAccessible(true);m.invoke(this,args);}
 private org.springframework.jdbc.core.JdbcTemplate sql()throws Exception{return(org.springframework.jdbc.core.JdbcTemplate)field("jdbc");}
 private PbacCarrierAdministration service()throws Exception{
  var context=new GenericApplicationContext();context.refresh();var mapping=new RequestMappingHandlerMapping();mapping.setApplicationContext(context);mapping.afterPropertiesSet();
  var controller=new ProbeController();
  for(var method:ProbeController.class.getDeclaredMethods()){
   var get=method.getAnnotation(GetMapping.class);var post=method.getAnnotation(PostMapping.class);if(get==null&&post==null)continue;
   mapping.registerMapping(RequestMappingInfo.paths(get==null?post.value():get.value()).methods(get==null?RequestMethod.POST:RequestMethod.GET).build(),controller,method);
  }
  var holder=new org.springframework.beans.factory.support.DefaultListableBeanFactory();holder.registerSingleton("mapping",mapping);
  var guard=new CodeOwnedCarrierHttpBindingOwnership(holder.getBeanProvider(RequestMappingHandlerMapping.class),com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD,com.tiny.platform.testsupport.OperationConfigurationFixture::load);
  return new PbacCarrierAdministration((javax.sql.DataSource)field("source"),(org.springframework.transaction.PlatformTransactionManager)field("manager"),
   (com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore)field("policies"),(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry)field("registry"),
   (java.time.Clock)field("clock"),java.time.ZoneOffset.UTC,java.time.Duration.ofMinutes(5),new tools.jackson.databind.ObjectMapper(),r->{},(a,b,c,d,e,f,g)->{},(a,b,c)->{},guard);
 }
 private static CarrierCommands.ApiEndpoint endpoint(String name,String uri,String verb){return new CarrierCommands.ApiEndpoint(name,name,uri,verb,true);}
 @Test void nativePositiveAndProtocolUnknownNoWrites()throws Exception{
  invoke("enableLeafCarriers",new Class[]{boolean.class},false);var service=service();
  assertEquals(0L,sql().queryForObject("SELECT COUNT(*) FROM role_permission rp JOIN permission p ON p.id=rp.permission_id WHERE p.permission_code='access:role:read'",Long.class));
  long id=service.create(CarrierKind.API_ENDPOINT,endpoint("native","/sys/roles","GET"));assertEquals("/sys/roles",service.detail(CarrierKind.API_ENDPOINT,id).uri());
  long count=sql().queryForObject("SELECT COUNT(*) FROM api_endpoint",Long.class);
  assertThrows(AccessDeniedException.class,()->service.create(CarrierKind.API_ENDPOINT,endpoint("protocol","/sys/users/current/active-scope","POST")));
  assertThrows(AccessDeniedException.class,()->service.create(CarrierKind.API_ENDPOINT,endpoint("unknown","/unknown-business","GET")));
  assertThrows(AccessDeniedException.class,()->service.update(CarrierKind.API_ENDPOINT,id,endpoint("bad","/sys/users/current/active-scope","POST")));
  assertEquals(count,sql().queryForObject("SELECT COUNT(*) FROM api_endpoint",Long.class));assertEquals("/sys/roles",service.detail(CarrierKind.API_ENDPOINT,id).uri());
 }
 @Test void wrongScopeAndMissingOriginalProofRejectWithoutWrites()throws Exception{
  invoke("enableLeafCarriers",new Class[]{boolean.class},true);var service=service();
  assertThrows(AccessDeniedException.class,()->service.create(CarrierKind.API_ENDPOINT,endpoint("wrongscope","/platform/tenant-baselines","GET")));
  assertEquals(0L,sql().queryForObject("SELECT COUNT(*) FROM api_endpoint",Long.class));
  com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
  assertThrows(com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected.class,()->service.create(CarrierKind.API_ENDPOINT,endpoint("no-proof","/sys/roles","GET")));
  assertEquals(0L,sql().queryForObject("SELECT COUNT(*) FROM api_endpoint",Long.class));
 }
 @Test void existingProtocolCannotEditDeleteOrRequirements()throws Exception{
  invoke("enableLeafCarriers",new Class[]{boolean.class},false);var service=service();long id=service.create(CarrierKind.API_ENDPOINT,endpoint("native","/sys/roles","GET"));
  sql().update("UPDATE api_endpoint SET uri='/sys/users/current/active-scope',method='POST' WHERE id=?",id);
  assertThrows(AccessDeniedException.class,()->service.update(CarrierKind.API_ENDPOINT,id,endpoint("escape","/sys/roles","GET")));
  assertThrows(AccessDeniedException.class,()->service.delete(CarrierKind.API_ENDPOINT,id));
  assertThrows(AccessDeniedException.class,()->service.delete(CarrierKind.API_ENDPOINT,new CarrierCommands.Batch(List.of(id))));
  assertThrows(AccessDeniedException.class,()->service.requirements(CarrierKind.API_ENDPOINT,id,new ResourceRequirements("0",List.of())));
  assertEquals("/sys/users/current/active-scope",sql().queryForObject("SELECT uri FROM api_endpoint WHERE id=?",String.class,id));
 }
}
