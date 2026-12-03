package com.tiny.platform.boot.pbac;

import com.tiny.platform.identityaccess.application.port.TenantInitialIdentity;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantInitialIdentity;
import com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.TenantProvisionCredentialPreparer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.tenantmanagement.infrastructure.spring.pbac.*;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated real storage proof; complete onboarding PDP/HTTP acceptance is a separate required gate. */
class NativeTenantProvisioningMySqlIT {
    private JdbcTemplate admin,jdbc;
    private String database;
    private TransactionTemplate transaction;
    private JdbcTenantInitialIdentity identities;
    private TenantProvisionCredentialPreparer credentials;
    private DriverManagerDataSource source;
    private final org.springframework.security.crypto.password.PasswordEncoder encoder=PasswordEncoderFactories.createDelegatingPasswordEncoder();
    @BeforeEach void setup() throws Exception {
        String password=System.getenv("DB_PASSWORD");if(password==null || password.isBlank())password=System.getenv("E2E_DB_PASSWORD");
        if(password==null || password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
        String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/",options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC&nullDatabaseMeansCurrent=true";
        admin=new JdbcTemplate(new DriverManagerDataSource(base+options,env("DB_USER","root"),password));
        database="tp_pbac_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+database+"`");
        source=new DriverManagerDataSource(base+database+options,env("DB_USER","root"),password);jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY AUTO_INCREMENT,user_code VARCHAR(64) NOT NULL UNIQUE,username VARCHAR(50) NOT NULL UNIQUE,nickname VARCHAR(100),email VARCHAR(100),phone VARCHAR(20),enabled BOOLEAN NOT NULL,account_non_expired BOOLEAN NOT NULL,account_non_locked BOOLEAN NOT NULL,credentials_non_expired BOOLEAN NOT NULL,failed_login_count INT NOT NULL)");
        jdbc.execute("CREATE TABLE tenant(id BIGINT PRIMARY KEY,lifecycle_status VARCHAR(16),deleted_at DATETIME)");
        jdbc.execute("CREATE TABLE role(id BIGINT PRIMARY KEY,tenant_id BIGINT,enabled BOOLEAN)");
        jdbc.execute("CREATE TABLE tenant_user(id BIGINT PRIMARY KEY AUTO_INCREMENT,tenant_id BIGINT,user_id BIGINT,status VARCHAR(16),is_default BOOLEAN,joined_at DATETIME(6),last_activated_at DATETIME(6),UNIQUE(tenant_id,user_id))");
        jdbc.execute("CREATE TABLE role_assignment(id BIGINT PRIMARY KEY AUTO_INCREMENT,principal_type VARCHAR(16),principal_id BIGINT,role_id BIGINT,tenant_id BIGINT,scope_type VARCHAR(16),scope_id BIGINT,status VARCHAR(16),start_time DATETIME(6),granted_by BIGINT,granted_at DATETIME(6))");
        for(String file:new String[]{"133-user-auth-credential-and-scope-policy-ddl.yaml","392-pbac-tenant-provision-credential.yaml"}){
            var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/"+file);migration.afterPropertiesSet();
        }
        jdbc.update("INSERT INTO tenant VALUES(21,'ACTIVE',NULL),(22,'ACTIVE',NULL)");jdbc.update("INSERT INTO role VALUES(31,21,TRUE),(32,22,TRUE)");
        transaction=new TransactionTemplate(new DataSourceTransactionManager(source));transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        identities=new JdbcTenantInitialIdentity(source,new ObjectMapper());credentials=new TenantProvisionCredentialPreparer(source,encoder);
    }
    @AfterEach void cleanup(){if(database!=null && database.matches("tp_pbac_[a-f0-9]{32}"))admin.execute("DROP DATABASE `"+database+"`");}
    private static String env(String name,String fallback){String value=System.getenv(name);return value==null||value.isBlank()?fallback:value;}
    private String prepared(){String handle=UUID.randomUUID().toString();jdbc.update("INSERT INTO pbac_tenant_provision_credential(handle,subject_id,definition_id,request_id,tenant_code,password_hash,expires_at) VALUES(?,7,'definition:exact','request-original','new-tenant',?,?)",handle,encoder.encode("test-only-native-password"),Timestamp.from(Instant.now().plusSeconds(300)));return handle;}
    private TenantInitialIdentity.Command command(String hash,long role){return new TenantInitialIdentity.Command(21,role,9,"native-admin","Admin",null,null,hash);}
    @Test void originalCredentialAndNativeIdentityCommitTogetherWithoutLegacyTables(){
        String handle=prepared();var result=transaction.execute(status->{String hash=credentials.consume(handle,7,"definition:exact","request-original","new-tenant",101,21);return identities.initialize(command(hash,31),()->{});});
        assertNotNull(result);assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM tenant_user WHERE tenant_id=21 AND user_id=? AND status='ACTIVE'",Integer.class,result.userId()));
        assertEquals("TENANT:21",jdbc.queryForObject("SELECT scope_key FROM user_auth_scope_policy",String.class));
        var material=new ObjectMapper().readTree(jdbc.queryForObject("SELECT authentication_configuration FROM user_auth_credential",String.class));
        assertTrue(encoder.matches("test-only-native-password",material.get("password").asString()));
        assertThrows(AccessDeniedException.class,()->transaction.execute(status->credentials.consume(handle,7,"definition:exact","request-original","new-tenant",101,21)));
    }
    @Test void authorityRevocationBeforeCommitRollsBackIdentityMembershipCredentialAndConsumption(){
        String handle=prepared();var calls=new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(AccessDeniedException.class,()->transaction.execute(status->{String hash=credentials.consume(handle,7,"definition:exact","request-original","new-tenant",101,21);return identities.initialize(command(hash,31),()->{if(calls.incrementAndGet()==2)throw new AccessDeniedException("revoked");});}));
        for(String table:new String[]{"user","tenant_user","role_assignment","user_auth_credential","user_auth_scope_policy"})assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM `"+table+"`",Integer.class));
        assertNull(jdbc.queryForObject("SELECT consumed_request_id FROM pbac_tenant_provision_credential WHERE handle=?",Long.class,handle));
    }
    @Test void changedSubmitterDefinitionOrRoleScopeCannotConsumeInitialAuthority(){
        String handle=prepared();assertThrows(AccessDeniedException.class,()->transaction.execute(status->credentials.consume(handle,9,"definition:exact","request-original","new-tenant",101,21)));
        assertThrows(AccessDeniedException.class,()->transaction.execute(status->credentials.consume(handle,7,"definition:replacement","request-original","new-tenant",101,21)));
        assertThrows(AccessDeniedException.class,()->transaction.execute(status->{String hash=credentials.consume(handle,7,"definition:exact","request-original","new-tenant",101,21);return identities.initialize(command(hash,32),()->{});}));
        assertNull(jdbc.queryForObject("SELECT consumed_request_id FROM pbac_tenant_provision_credential WHERE handle=?",Long.class,handle));
    }
    private record BaselineFixture(JdbcTenantBaselineInstantiation commands,String id,String digest){}
    private BaselineFixture baseline() throws Exception {
        jdbc.execute("ALTER TABLE role MODIFY id BIGINT NOT NULL AUTO_INCREMENT, ADD role_level VARCHAR(16), ADD code VARCHAR(50), ADD name VARCHAR(50), ADD description VARCHAR(100), ADD builtin BOOLEAN, ADD risk_level VARCHAR(16), ADD approval_mode VARCHAR(16), ADD created_at DATETIME, ADD updated_at DATETIME");
        migrate("114-permission-refactor-phase-a-ddl.yaml");
        String carriers=resource("125-split-resource-carrier-tables.yaml");
        for(String table:List.of("menu","ui_action","api_endpoint")){
            var matcher=java.util.regex.Pattern.compile("CREATE TABLE IF NOT EXISTS `"+table+"` \\([\\s\\S]*?;",java.util.regex.Pattern.MULTILINE).matcher(carriers);
            if(!matcher.find())throw new IllegalStateException("Actual carrier DDL missing");jdbc.execute(matcher.group());
        }
        migrate("126-carrier-permission-requirement-tables.yaml");migrate("128-carrier-id-autoincrement-safe-migration.yaml");
        var conditionDdl=java.util.regex.Pattern.compile("CREATE TABLE pbac_grant_condition \\([\\s\\S]*?;").matcher(resource("386-pbac-durable-delegation-source-proof.yaml"));
        assertTrue(conditionDdl.find());jdbc.execute(conditionDdl.group());
        migrate("187-workflow-governance-asset.yaml");
        jdbc.execute("CREATE TABLE workflow_governance_asset_head(asset_type VARCHAR(32),asset_key VARCHAR(128),asset_id BIGINT,revision BIGINT)");
        migrate("398-pbac-native-tenant-baseline.yaml");
        var payload=Map.of("schemaVersion",1,"templateKind","TENANT_BASELINE","roles",List.of(Map.of("code","ROLE_CUSTOM_ADMIN","name","Native administrator","description","","initialAdministrator",true,"grants",List.of(Map.of("action","sample:item:read","condition",Map.of("kind","constant","value",false))))),
            "policies",List.of(Map.of("id","item-read","action","sample:item:read","effect","ALLOW","condition",Map.of("kind","constant","value",true),"obligations",List.of())),
            "carriers",List.of(Map.of("key","page","type","menu","parentKey","","definition",Map.of("name","Page","path","/native","enabled",true),"requirements",List.of()),
                Map.of("key","view","type","ui_action","parentKey","page","definition",Map.of("name","View","code","view","pagePath","/native","enabled",true),"requirements",List.of(Map.of("group",2,"action","sample:item:read","negated",true))),
                Map.of("key","endpoint","type","api_endpoint","parentKey","","definition",Map.of("name","Read","method","GET","uriTemplate","/sample/items/{id}","executionPoint","sample.read","enabled",true),"requirements",List.of(Map.of("group",0,"action","sample:item:read","negated",false)))));
        var mapper=new ObjectMapper();String document=mapper.writeValueAsString(payload);
        jdbc.update("INSERT INTO workflow_governance_asset(id,scope_type,tenant_id,asset_type,asset_key,asset_name,action_code,version,status,payload_json) VALUES(41,'PLATFORM',NULL,'TEMPLATE','native','Native','PUBLISH',1,'PUBLISHED',?)",document);
        jdbc.update("INSERT INTO workflow_governance_asset_head VALUES('TEMPLATE','native',41,1)");jdbc.update("INSERT INTO tenant VALUES(23,'ACTIVE',NULL)");
        var registry=new OperationRegistry(List.of(new OperationRegistry.Operation("sample:item:read","sample-item",Set.of("sample.read"),new AttributeSchema(Map.of()))));
        var reader=new NativeTenantBaseline(source,mapper,new TenantBaselineTemplateValidator(registry,mapper),registry);
        String digest=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(document.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return new BaselineFixture(new JdbcTenantBaselineInstantiation(source,reader,mapper,com.tiny.platform.testsupport.OperationConfigurationFixture.load()),"41",digest);
    }
    private static String resource(String name)throws Exception {try(var stream=NativeTenantProvisioningMySqlIT.class.getClassLoader().getResourceAsStream("db/changelog/"+name)){if(stream==null)throw new IllegalStateException("DDL missing");return new String(stream.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}}
    private void migrate(String file)throws Exception {var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog("classpath:db/changelog/"+file);migration.afterPropertiesSet();}
    @Test void explicitBaselinePreservesConditionsNamespacesRequirementsAndProvenance()throws Exception {
        var fixture=baseline();var snapshot=new NativeTenantBaseline.Snapshot(fixture.id(),"1","native",fixture.digest(),Map.of());
        var result=transaction.execute(status->fixture.commands().instantiate(23,9,snapshot,()->{}));
        assertEquals("ROLE_CUSTOM_ADMIN",jdbc.queryForObject("SELECT code FROM role WHERE id=?",String.class,result.initialAdministratorRoleId()));
        assertEquals(false,new ObjectMapper().readTree(jdbc.queryForObject("SELECT condition_document FROM pbac_grant_condition",String.class)).get("value").asBoolean());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission WHERE tenant_id=23",Integer.class));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM ui_action_permission_requirement WHERE requirement_group=2 AND negated=TRUE AND tenant_id=23",Integer.class));
        assertEquals(fixture.digest(),jdbc.queryForObject("SELECT template_sha256 FROM pbac_tenant_baseline WHERE tenant_id=23",String.class));
        assertThrows(AccessDeniedException.class,()->transaction.execute(status->fixture.commands().instantiate(23,9,snapshot,()->{})));
    }
    @Test void baselineAuthorityRevocationRollsBackEveryNativeCarrierAndBinding()throws Exception {
        var fixture=baseline();var calls=new java.util.concurrent.atomic.AtomicInteger();var snapshot=new NativeTenantBaseline.Snapshot(fixture.id(),"1","native",fixture.digest(),Map.of());
        assertThrows(AccessDeniedException.class,()->transaction.execute(status->fixture.commands().instantiate(23,9,snapshot,()->{if(calls.incrementAndGet()==2)throw new AccessDeniedException("revoked");})));
        for(String table:List.of("role","permission","menu","ui_action","api_endpoint","role_permission","pbac_tenant_baseline"))assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE tenant_id=23",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM pbac_grant_condition",Integer.class));
    }
}
