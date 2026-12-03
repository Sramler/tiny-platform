package com.tiny.platform.boot.pbac;
import java.util.Set;

import com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.junit.jupiter.api.AfterEach;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import static org.assertj.core.api.Assertions.*;

/** Actual same-EMF repository and production MANDATORY service on the native engine-end transaction. */
class WorkflowTenantOnboardingActualAuditMySqlIT extends WorkflowTenantOnboardingEngineEndMySqlIT {
    AuthorizationAuditService actualAudit;AnnotationConfigApplicationContext actualAuditContext;
    @Configuration(proxyBeanMethods=false) @EnableTransactionManagement static class ActualAuditTransactions {}
    @AfterEach void closeActualAuditContext(){if(actualAuditContext!=null)actualAuditContext.close();}
    @Override protected AuthorizationAuditService onboardingAudit(){
        try{migrate("081-authorization-audit-log.yaml");}catch(Exception failure){throw new IllegalStateException("Actual audit schema migration failed",failure);}
        var entityManager=SharedEntityManagerCreator.createSharedEntityManager(Objects.requireNonNull(factory.getObject()));
        var repository=new JpaRepositoryFactory(entityManager).getRepository(AuthorizationAuditLogRepository.class);
        actualAuditContext=new AnnotationConfigApplicationContext();actualAuditContext.register(ActualAuditTransactions.class);
        actualAuditContext.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,()->Objects.requireNonNull(preparedTransaction.getTransactionManager()));
        actualAuditContext.registerBean(AuthorizationAuditLogRepository.class,()->repository);
        actualAuditContext.registerBean(tools.jackson.databind.ObjectMapper.class,()->mapper);
        actualAuditContext.registerBean(com.tiny.platform.infrastructure.auth.audit.service.DurableAuthorizationAuditWriter.class,()->entry->{throw new AssertionError("Business mutation must not use independent decision writer");});
        actualAuditContext.registerBean(AuthorizationAuditService.class);actualAuditContext.refresh();
        actualAudit=actualAuditContext.getBean(AuthorizationAuditService.class);return actualAudit;
    }
    @Test void actualMandatoryAuditBeanCommitsOriginalApproverWithNativeEngineEnd()throws Exception{
        onboardingFixture();execute();
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(onboardingInstance).count()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tenant",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT actor_user_id FROM authorization_audit_log WHERE module='tenant-provision' AND resource_permission=?",Long.class,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("tenant.provision.create")).action()))).isEqualTo(7L);
        assertThat(jdbc.queryForObject("SELECT scope_type FROM authorization_audit_log WHERE module='tenant-provision'",String.class)).isEqualTo("PLATFORM");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM native_workflow_mutation_audit",Integer.class)).isZero();
    }
    @Test void actualAuditInsertFailureRollsBackNativeProvisioningAndEngineEndForExactRetry()throws Exception{
        onboardingFixture();int originalCredentials=jdbc.queryForObject("SELECT COUNT(*) FROM user_auth_credential",Integer.class);long originalEpoch=jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1",Long.class);jdbc.execute("CREATE TRIGGER reject_owned_onboarding_audit BEFORE INSERT ON authorization_audit_log FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='owned actual audit failure'");
        assertThatThrownBy(this::execute).isInstanceOf(java.util.concurrent.CompletionException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM tenant",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pbac_tenant_baseline",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_auth_credential",Integer.class)).isEqualTo(originalCredentials);
        assertThat(jdbc.queryForObject("SELECT consumed_request_id FROM pbac_tenant_provision_credential",Object.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT epoch FROM pbac_policy_head WHERE id=1",Long.class)).isEqualTo(originalEpoch);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(onboardingInstance).count()).isEqualTo(1);
        jdbc.execute("DROP TRIGGER reject_owned_onboarding_audit");execute();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log WHERE module='tenant-provision'",Integer.class)).isEqualTo(1);
        assertThat(engine.getRuntimeService().createProcessInstanceQuery().processInstanceId(onboardingInstance).count()).isZero();
    }
    @Test void actualAuditBeanRequiresOwningTransactionRatherThanIndependentWrite()throws Exception{
        onboardingFixture();assertThatThrownBy(()->actualAudit.logDelegatedWorkflowMutation(7,"tenant-provision",((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("tenant.provision.create")).action()),"{}"))
            .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM authorization_audit_log",Integer.class)).isZero();
    }
}
