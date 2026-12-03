package com.tiny.platform.boot;
import com.tiny.platform.infrastructure.auth.resource.pbac.CarrierHttpBindingOwnership;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
@Configuration(proxyBeanMethods=false)
public class CarrierHttpOwnershipConfiguration {
 @Bean @org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
 com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager tinyAuthorizationManager(javax.sql.DataSource dataSource,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry operations,@org.springframework.beans.factory.annotation.Qualifier("nativeCredentialClock") java.time.Clock clock){
  var catalog=com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.persistent(new com.tiny.platform.accesscontrol.adapter.web.pbac.JdbcHttpResourceBindingSource(dataSource,operations),clock);
  catalog.snapshot(); // Fail startup on incomplete deployed resource registration, after Liquibase.
  return catalog;
 }
 @Bean CarrierHttpBindingOwnership carrierHttpBindingOwnership(@org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping") ObjectProvider<RequestMappingHandlerMapping> mappings,ObjectProvider<com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry> operations,com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager catalog){return new CodeOwnedCarrierHttpBindingOwnership(mappings,catalog,operations::getObject);}
}
