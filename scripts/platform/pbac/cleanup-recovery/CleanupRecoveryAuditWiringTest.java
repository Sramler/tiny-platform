import java.lang.reflect.Proxy;import java.util.*;
import org.springframework.context.annotation.*;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.jdbc.datasource.*;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import com.tiny.platform.infrastructure.export.demo.NativeDemoCleanupRecoveryMaintenance;
/** Real Spring AOP/transaction-interceptor boundary, no DB or mocked transaction interception. */
public final class CleanupRecoveryAuditWiringTest {
 @Configuration(proxyBeanMethods=false) @EnableTransactionManagement static class Config{}
 public static void main(String[] args){
  var source=new DriverManagerDataSource();var manager=new DataSourceTransactionManager(source);
  var repository=(AuthorizationAuditLogRepository)Proxy.newProxyInstance(CleanupRecoveryAuditWiringTest.class.getClassLoader(),new Class<?>[]{AuthorizationAuditLogRepository.class},(p,m,a)->{throw new AssertionError("Repository must not be reached without owning transaction");});
  try(var context=new AnnotationConfigApplicationContext()){
   context.register(Config.class);context.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,()->manager);
   context.registerBean(CleanupRecoveryAudit.class,()->new CleanupRecoveryAudit(repository,new tools.jackson.databind.ObjectMapper(),"unit-test-operator",source,manager));context.refresh();
   var audit=context.getBean(NativeDemoCleanupRecoveryMaintenance.BoundAudit.class);
   if(!org.springframework.aop.support.AopUtils.isAopProxy(audit)||audit.dataSource()!=source||audit.transactionManager()!=manager)throw new AssertionError("Real bound proxy required");
   try{audit.accept(List.of());throw new AssertionError("Mandatory transaction was not enforced");}catch(org.springframework.transaction.IllegalTransactionStateException expected){}
   System.out.println("Real Spring MANDATORY audit proxy wiring passed; no DB opened");
  }
 }
}
