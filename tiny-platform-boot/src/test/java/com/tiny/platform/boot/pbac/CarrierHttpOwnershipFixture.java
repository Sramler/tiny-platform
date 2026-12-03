package com.tiny.platform.boot.pbac;
import com.tiny.platform.boot.CodeOwnedCarrierHttpBindingOwnership;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
/** Explicit actual native routes for domain fixtures, never an unknown-route permit fallback. */
public final class CarrierHttpOwnershipFixture {
 static class Controller {
  @GetMapping("/sys/roles") public void roles(){}
  @GetMapping("/sys/permissions") public void permissions(){}
  @GetMapping("/sys/menus") public void menus(){}
  @GetMapping("/sys/roles/{id}") public void role(@PathVariable("id")long id){}
 }
 public static CodeOwnedCarrierHttpBindingOwnership ownership(){
  var context=new GenericApplicationContext();context.refresh();var mapping=new RequestMappingHandlerMapping();mapping.setApplicationContext(context);mapping.afterPropertiesSet();var controller=new Controller();
  for(var method:Controller.class.getDeclaredMethods()){var annotation=method.getAnnotation(GetMapping.class);if(annotation==null)continue;mapping.registerMapping(RequestMappingInfo.paths(annotation.value()).methods(RequestMethod.GET).build(),controller,method);}
  var factory=new org.springframework.beans.factory.support.DefaultListableBeanFactory();factory.registerSingleton("mapping",mapping);return new CodeOwnedCarrierHttpBindingOwnership(factory.getBeanProvider(RequestMappingHandlerMapping.class),com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD,com.tiny.platform.testsupport.OperationConfigurationFixture::load);
 }
}
