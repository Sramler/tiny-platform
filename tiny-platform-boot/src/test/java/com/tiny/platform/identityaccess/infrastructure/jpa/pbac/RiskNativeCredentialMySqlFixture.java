package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
/** Owned adapter schema: actual133/183/408 migrations plus explicit minimal identity/membership preconditions. No role is granted. */
abstract class RiskNativeCredentialMySqlFixture {
 JdbcTemplate admin,jdbc;DataSource source;String database;
 final BCryptPasswordEncoder encoder=new BCryptPasswordEncoder(4);
 final Instant issuedAt=Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
 Clock clock=Clock.fixed(issuedAt.plusSeconds(60),ZoneOffset.UTC);
 JdbcCredentialRealmVerifier verifier;JdbcCredentialAuthenticationAcceptance credentials;JdbcActiveScopeCredentialAcceptance acceptance;
 VerifiedCredentialContext.Snapshot original;
 void prepareNative()throws Exception{
  String password=System.getenv("DB_PASSWORD");if(password==null||password.isBlank())throw new IllegalStateException("DB_PASSWORD required");
  String base="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/",options="?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC",user=env("DB_USER","root");
  admin=new JdbcTemplate(new DriverManagerDataSource(base+options,user,password));database="tp_pbac_"+UUID.randomUUID().toString().replace("-","");admin.execute("CREATE DATABASE `"+database+"`");source=new DriverManagerDataSource(base+database+options,user,password);jdbc=new JdbcTemplate(source);
  jdbc.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY,nickname VARCHAR(100),email VARCHAR(254),phone VARCHAR(50),enabled BOOLEAN,account_non_expired BOOLEAN,account_non_locked BOOLEAN,credentials_non_expired BOOLEAN)");
  jdbc.execute("CREATE TABLE tenant(id BIGINT PRIMARY KEY,enabled BOOLEAN,lifecycle_status VARCHAR(32),expires_at DATETIME)");
  jdbc.execute("CREATE TABLE tenant_user(id BIGINT PRIMARY KEY,tenant_id BIGINT,user_id BIGINT,status VARCHAR(32),joined_at DATETIME,left_at DATETIME,UNIQUE(tenant_id,user_id))");
  jdbc.execute("CREATE TABLE platform_user_profile(id BIGINT PRIMARY KEY,user_id BIGINT UNIQUE,status VARCHAR(32),display_name VARCHAR(100))");
  jdbc.execute("INSERT INTO `user` VALUES(7,'Owned native actor',NULL,NULL,TRUE,TRUE,TRUE,TRUE)");jdbc.execute("INSERT INTO tenant VALUES(1,TRUE,'ACTIVE',NULL),(2,TRUE,'ACTIVE',NULL)");jdbc.execute("INSERT INTO tenant_user VALUES(1,1,7,'ACTIVE','2000-01-01',NULL),(2,2,7,'ACTIVE','2000-01-01',NULL)");jdbc.execute("INSERT INTO platform_user_profile VALUES(1,7,'ACTIVE','Owned platform actor')");
  Path root=Path.of("").toAbsolutePath();while(root!=null&&!Files.exists(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/183-user-token-security-state.yaml")))root=root.getParent();if(root==null)throw new IllegalStateException("Repository migrations required");
  migrate(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/025b-create-oauth2-authorization-tables.yaml"));migrate(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/133-user-auth-credential-and-scope-policy-ddl.yaml"));migrate(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/183-user-token-security-state.yaml"));
  beforeNativeMigration();
  String explicit=System.getProperty("pbac.test.native-credential-migration");Path nativeMigration=explicit==null?root.resolve("tiny-platform-boot/src/main/resources/db/changelog/408-native-credential-realm.yaml"):Path.of(explicit);migrate(nativeMigration);
  password("TENANT",1L,"password-a");password("TENANT",2L,"password-b");password("PLATFORM",null,"password-platform");
  verifier=new JdbcCredentialRealmVerifier(source,Clock.fixed(issuedAt,ZoneOffset.UTC),ZoneOffset.UTC,encoder::matches,3,Duration.ofMinutes(15));credentials=new JdbcCredentialAuthenticationAcceptance(source,Clock.fixed(issuedAt,ZoneOffset.UTC),ZoneOffset.UTC);acceptance=new JdbcActiveScopeCredentialAcceptance(source,clock,ZoneOffset.UTC);
  var proof=verifier.verifyFreshPassword(7,target(1L),"password-a",issuedAt.plusSeconds(300));original=credentials.acceptFresh(List.of(proof),target(1L),issuedAt.plusSeconds(300));
  verifier=new JdbcCredentialRealmVerifier(source,clock,ZoneOffset.UTC,encoder::matches,3,Duration.ofMinutes(15));credentials=new JdbcCredentialAuthenticationAcceptance(source,clock,ZoneOffset.UTC);
 }
 void beforeNativeMigration(){}
 void migrate(Path file)throws Exception{if(!Files.isRegularFile(file))throw new IllegalStateException("Actual migration file required");var migration=new SpringLiquibase();migration.setDataSource(source);migration.setChangeLog(file.toUri().toString());migration.afterPropertiesSet();}
 void password(String scope,Long tenant,String clear){jdbc.update("INSERT INTO user_auth_credential(user_id,authentication_provider,authentication_type,authentication_configuration,realm_type,realm_scope_id,credential_generation) VALUES(7,'LOCAL','PASSWORD',JSON_OBJECT('password',?),?,?,1)",encoder.encode(clear),scope,tenant);long id=jdbc.queryForObject("SELECT id FROM user_auth_credential WHERE user_id=7 AND realm_key=?",Long.class,tenant==null?scope:"TENANT:"+tenant);policy(id,scope,tenant);}
 void policy(long id,String scope,Long tenant){jdbc.update("INSERT INTO user_auth_scope_policy(credential_id,scope_type,scope_id,scope_key,is_method_enabled) VALUES(?,?,?,?,TRUE)",id,scope,tenant,tenant==null?scope:"TENANT:"+tenant);}
 void useExplicitGlobalPassword(){VerifiedCredentialContext.clear();jdbc.update("DELETE p FROM user_auth_scope_policy p JOIN user_auth_credential c ON c.id=p.credential_id WHERE c.user_id=7 AND c.authentication_type='PASSWORD'");jdbc.update("DELETE FROM user_auth_credential WHERE user_id=7 AND authentication_type='PASSWORD'");password("GLOBAL",null,"password-global");long id=jdbc.queryForObject("SELECT id FROM user_auth_credential WHERE realm_key='GLOBAL'",Long.class);policy(id,"TENANT",1L);policy(id,"TENANT",2L);policy(id,"PLATFORM",null);var proof=verifier.verifyFreshPassword(7,target(1L),"password-global",original.authenticationUntil());original=credentials.acceptFresh(List.of(proof),target(1L),original.authenticationUntil());}
 void cleanupNative(){VerifiedCredentialContext.clear();if(database!=null&&database.matches("tp_pbac_[a-f0-9]{32}"))admin.execute("DROP DATABASE `"+database+"`");}
 static ActiveScopeCredentialAcceptance.Target target(Long tenant){return new ActiveScopeCredentialAcceptance.Target(tenant==null?"PLATFORM":"TENANT",tenant,tenant);}
 static String env(String name,String fallback){String value=System.getenv(name);return value==null||value.isBlank()?fallback:value;}
}
