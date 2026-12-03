package com.tiny.platform.boot.pbac;
import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;
import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import com.tiny.platform.infrastructure.auth.audit.service.*;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcNativeAvatarCommands;
import com.tiny.platform.identityaccess.application.port.NativeAvatarCommands;
import java.time.*;import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import static org.junit.jupiter.api.Assertions.*;
/** One EMF/JpaTM for native JDBC image and actual production MANDATORY audit; real original source fixture. */
class NativeAvatarActualAuditMySqlIT extends NativeAvatarCommandsMySqlIT {
 LocalContainerEntityManagerFactoryBean factory;AnnotationConfigApplicationContext context;AuthorizationAuditService auditBean;
 @Configuration(proxyBeanMethods=false) @EnableTransactionManagement static class Transactions{}
 @BeforeEach void actualAuditFixture(){
  factory=new LocalContainerEntityManagerFactoryBean();factory.setDataSource(source);factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());factory.setManagedTypes(PersistenceManagedTypes.of(AuthorizationAuditLog.class.getName()));factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto","none"));factory.afterPropertiesSet();
  var manager=new JpaTransactionManager(Objects.requireNonNull(factory.getObject()));manager.setDataSource(source);
  var repository=new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(factory.getObject())).getRepository(AuthorizationAuditLogRepository.class);
  context=new AnnotationConfigApplicationContext();context.register(Transactions.class);context.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,()->manager);context.registerBean(AuthorizationAuditLogRepository.class,()->repository);context.registerBean(tools.jackson.databind.ObjectMapper.class,()->new tools.jackson.databind.ObjectMapper());context.registerBean(DurableAuthorizationAuditWriter.class,()->entry->{throw new AssertionError("Actual avatar mutation cannot use independent audit transaction");});context.registerBean(AuthorizationAuditService.class);context.refresh();auditBean=context.getBean(AuthorizationAuditService.class);
  avatars.close();avatars=new JdbcNativeAvatarCommands(com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy.defaults(),source,manager,policies,avatarRegistry,clock,ZoneOffset.UTC,Duration.ofMinutes(5),records->{audit();},m->auditBean.logNativeAvatarMutation(m.actor(),m.action(),"{\"commandId\":\""+m.commandId()+"\",\"payloadSha256\":\""+m.payloadHash()+"\"}"),(tenant,additional)->{},(request,until)->until);
 }
 @AfterEach void closeAudit(){if(context!=null)context.close();if(factory!=null)factory.destroy();}
 @Test void avatarActualMandatoryAuditCommitsExactOriginalActorScope()throws Exception{avatars.uploadOwn(uploadCommand("0"));assertEquals(7,jdbc.queryForObject("SELECT actor_user_id FROM authorization_audit_log WHERE module='native-avatar'",Integer.class));assertEquals("TENANT",jdbc.queryForObject("SELECT scope_type FROM authorization_audit_log WHERE module='native-avatar'",String.class));assertEquals(11,jdbc.queryForObject("SELECT scope_id FROM authorization_audit_log WHERE module='native-avatar'",Integer.class));}
 @Test void avatarActualAuditSqlFailureRollsBackBlobReceiptAndAllowsExactRetry()throws Exception{var command=uploadCommand("0");jdbc.execute("CREATE TRIGGER owned_avatar_audit_failure BEFORE INSERT ON authorization_audit_log FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='owned avatar audit SQL failure'");assertThrows(RuntimeException.class,()->avatars.uploadOwn(command));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM user_scope_avatar",Integer.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_avatar_command_receipt",Integer.class));jdbc.execute("DROP TRIGGER owned_avatar_audit_failure");avatars.uploadOwn(command);assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='native-avatar'",Integer.class));}
 @Test void avatarAuditCannotCommitWithoutOwningMutationTransaction(){assertThrows(org.springframework.transaction.IllegalTransactionStateException.class,()->auditBean.logNativeAvatarMutation(7,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("avatar.write")).action()),"{}"));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='native-avatar'",Integer.class));}
}
