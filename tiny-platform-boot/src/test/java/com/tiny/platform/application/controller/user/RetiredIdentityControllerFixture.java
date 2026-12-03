package com.tiny.platform.application.controller.user;
import java.lang.reflect.*;
import java.util.*;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
/** Only verifies retired HTTP mappings; production authentication/PBAC composition is tested separately. */
final class RetiredIdentityControllerFixture{
 static MockMvc mvc()throws Exception{
  var constructors=UserController.class.getConstructors();
  var chosen=Arrays.stream(constructors).filter(c->c.isAnnotationPresent(org.springframework.beans.factory.annotation.Autowired.class)).findFirst().orElseGet(()->Arrays.stream(constructors).max(Comparator.comparingInt(Constructor::getParameterCount)).orElseThrow());
  Object[] dependencies=Arrays.stream(chosen.getParameterTypes()).map(Mockito::mock).toArray();
  return MockMvcBuilders.standaloneSetup(chosen.newInstance(dependencies)).build();
 }
}
