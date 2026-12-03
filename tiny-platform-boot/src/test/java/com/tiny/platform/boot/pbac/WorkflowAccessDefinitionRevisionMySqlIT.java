package com.tiny.platform.boot.pbac;

import java.util.UUID;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

/** Real 402 migration: all native writers share business CAS without mutating source-proof generations. */
class WorkflowAccessDefinitionRevisionMySqlIT {
    JdbcTemplate admin,jdbc;String database;DriverManagerDataSource source;TransactionTemplate transaction;
    @BeforeEach void setup()throws Exception {
        String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
        String prefix=env("PBAC_TEST_DATABASE_PREFIX","tp_pbac_");if(!prefix.matches("tp_pbac_(?:[a-f0-9]{16}_)?"))throw new IllegalArgumentException("Isolated test namespace required");
        String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/";
        String options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC&connectTimeout=5000&socketTimeout=30000";
        admin=new JdbcTemplate(new DriverManagerDataSource(base+options,env("DB_USER","root"),password));database=prefix+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+database+"`");
        source=new DriverManagerDataSource(base+database+options,env("DB_USER","root"),password);jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE role(id BIGINT PRIMARY KEY,tenant_id BIGINT,role_level VARCHAR(16),code VARCHAR(50),name VARCHAR(50),description VARCHAR(100),enabled BOOLEAN,builtin BOOLEAN,risk_level VARCHAR(10),approval_mode VARCHAR(16),updated_at TIMESTAMP NULL)");
        jdbc.execute("CREATE TABLE permission(id BIGINT PRIMARY KEY,tenant_id BIGINT,permission_code VARCHAR(100),permission_name VARCHAR(100),module_code VARCHAR(50),action_code VARCHAR(50),permission_type VARCHAR(20),description VARCHAR(100),enabled BOOLEAN,built_in_flag BOOLEAN,updated_at TIMESTAMP NULL)");
        jdbc.execute("INSERT INTO role VALUES(1,NULL,'PLATFORM','NATIVE','Original','before',TRUE,FALSE,'LOW','NONE',NULL)");
        jdbc.update("INSERT INTO permission VALUES(2,NULL,?,'Original','native','write',?,'before',TRUE,FALSE,NULL)",initialPermissionCode(),initialPermissionType());
        var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/402-pbac-access-definition-revision.yaml");migration.afterPropertiesSet();
        var governance=new SpringLiquibase();governance.setDataSource(source);governance.setChangeLog("classpath:db/changelog/426-human-policy-governance-entitlement.yaml");governance.afterPropertiesSet();
        transaction=new TransactionTemplate(new DataSourceTransactionManager(source));transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }
    protected String initialPermissionCode(){return "native:record:write";}
    protected String initialPermissionType(){return "FUNCTION";}
    @AfterEach void cleanup(){if(admin!=null&&database!=null)admin.execute("DROP DATABASE IF EXISTS `"+database+"`");}
    @Test void metadataWritesAdvanceRevisionAndRejectStaleRoleAndPermissionCommands() {
        assertThat(jdbc.update("UPDATE role SET name='Changed',risk_level='HIGH' WHERE id=1 AND definition_revision=1")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT definition_revision FROM role WHERE id=1",Long.class)).isEqualTo(2L);
        assertThat(jdbc.update("UPDATE role SET description='stale' WHERE id=1 AND definition_revision=1")).isZero();
        assertThat(jdbc.update("UPDATE permission SET description='Changed',module_code='new_module' WHERE id=2 AND definition_revision=1")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT definition_revision FROM permission WHERE id=2",Long.class)).isEqualTo(2L);
        assertThat(jdbc.update("UPDATE permission SET permission_name='stale' WHERE id=2 AND definition_revision=1")).isZero();
        jdbc.update("UPDATE role SET definition_revision=99,updated_at=CURRENT_TIMESTAMP WHERE id=1");
        jdbc.update("UPDATE permission SET definition_revision=99,updated_at=CURRENT_TIMESTAMP WHERE id=2");
        assertThat(jdbc.queryForObject("SELECT definition_revision FROM role WHERE id=1",Long.class)).isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT definition_revision FROM permission WHERE id=2",Long.class)).isEqualTo(2L);
    }
    @Test void failedNativeTransactionRollsBackDefinitionAndRevisionTogether() {
        assertThatThrownBy(()->transaction.executeWithoutResult(tx->{jdbc.update("UPDATE role SET description='uncommitted' WHERE id=1 AND definition_revision=1");jdbc.update("UPDATE permission SET enabled=FALSE WHERE id=2 AND definition_revision=1");throw new IllegalStateException("audit unavailable");})).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("SELECT definition_revision FROM role WHERE id=1",Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT definition_revision FROM permission WHERE id=2",Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT description FROM role WHERE id=1",String.class)).isEqualTo("before");
        assertThat(jdbc.queryForObject("SELECT enabled FROM permission WHERE id=2",Boolean.class)).isTrue();
    }
    private static String env(String key,String fallback){String value=System.getenv(key);return value==null||value.isBlank()?fallback:value;}
}
