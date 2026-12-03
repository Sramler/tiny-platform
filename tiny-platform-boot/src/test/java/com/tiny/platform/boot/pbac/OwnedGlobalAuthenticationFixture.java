package com.tiny.platform.boot.pbac;
import com.tiny.platform.core.oauth.security.TokenSecurityStateService;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
/** Explicit original GLOBAL-material issuer for owned policy tests; full408 migration has separate startup coverage. */
public final class OwnedGlobalAuthenticationFixture {
 private OwnedGlobalAuthenticationFixture(){}
 public static VerifiedCredentialContext.Snapshot originalIssuer(JdbcTemplate jdbc,long actor,Long tenant,Clock clock,Set<String> factors,Instant until){
  Instant now=clock.instant();
  if(actor<=0||until==null||!now.isBefore(until)||until.isAfter(now.plusSeconds(1800))||factors.isEmpty()||!Set.of("FACTOR_PASSWORD","FACTOR_TOTP").containsAll(factors))throw new IllegalArgumentException("Explicit bounded original issuer required");
  installActualMaterialSchema(jdbc);
  String scope=tenant==null?"PLATFORM":"TENANT",key=tenant==null?"PLATFORM":"TENANT:"+tenant;
  var state=new TokenSecurityStateService(new NamedParameterJdbcTemplate(jdbc.getDataSource())).resolveEffectiveState(actor,tenant,scope,tenant);
  var rows=jdbc.queryForList("SELECT scope_type,token_version,token_not_before FROM user_token_security_state WHERE user_id=? AND ((scope_type='GLOBAL' AND normalized_tenant_id=0 AND normalized_scope_id=0) OR (scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=?))",actor,scope,tenant==null?0:tenant,tenant==null?0:tenant);
  if(rows.size()!=2)throw new IllegalStateException("Original strong pair required");
  var global=rows.stream().filter(row->"GLOBAL".equals(row.get("scope_type"))).findFirst().orElseThrow();
  var exact=rows.stream().filter(row->scope.equals(row.get("scope_type"))).findFirst().orElseThrow();
  var origin=new CredentialRealmProof.VerificationOrigin(global.get("token_version").toString(),instant(global.get("token_not_before")),scope,tenant,tenant,exact.get("token_version").toString(),instant(exact.get("token_not_before")));
  var proofs=new ArrayList<CredentialRealmProof>();
  for(String factor:new TreeSet<>(factors)){
   String method=factor.substring(7);
   var materials=jdbc.queryForList("SELECT id,credential_generation FROM user_auth_credential WHERE user_id=? AND authentication_provider='LOCAL' AND authentication_type=? AND realm_key='GLOBAL'",actor,method);
   if(materials.isEmpty()){
    jdbc.update("INSERT INTO user_auth_credential(user_id,authentication_provider,authentication_type,authentication_configuration,realm_type,realm_scope_id,credential_generation) VALUES(?,'LOCAL',?,?,'GLOBAL',NULL,1)",actor,method,"TOTP".equals(method)?"{\"activated\":true,\"secretKey\":\"JBSWY3DPEHPK3PXP\"}":"{}");
    materials=jdbc.queryForList("SELECT id,credential_generation FROM user_auth_credential WHERE user_id=? AND authentication_provider='LOCAL' AND authentication_type=? AND realm_key='GLOBAL'",actor,method);
   }
   if(materials.size()!=1)throw new IllegalStateException("Unique original material required");
   long id=((Number)materials.getFirst().get("id")).longValue();
   var policies=jdbc.queryForList("SELECT is_method_enabled FROM user_auth_scope_policy WHERE credential_id=? AND BINARY scope_key=BINARY ?",id,key);
   if(policies.isEmpty())jdbc.update("INSERT INTO user_auth_scope_policy(credential_id,scope_type,scope_id,scope_key,is_method_enabled) VALUES(?,?,?,?,TRUE)",id,scope,tenant,key);
   else if(policies.size()!=1||!enabled(policies.getFirst().get("is_method_enabled")))throw new IllegalStateException("Original issuer cannot reenable revoked policy");
   proofs.add(new CredentialRealmProof(actor,id,((Number)materials.getFirst().get("credential_generation")).longValue(),new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),factor,now,origin));
  }
  return new VerifiedCredentialContext.Snapshot(actor,tenant,scope,tenant,state.tokenSecurityVersion(),state.tokenNotBefore().toInstant(ZoneOffset.UTC),until,until,proofs,VerifiedCredentialContext.Kind.REQUEST);
 }
 private static void installActualMaterialSchema(JdbcTemplate jdbc){
  try{
   Path root=Path.of("").toAbsolutePath();while(root!=null&&!Files.exists(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/133-user-auth-credential-and-scope-policy-ddl.yaml")))root=root.getParent();
   if(root==null)throw new IllegalStateException("Actual material migrations required");
   if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='user_auth_credential'",Integer.class)==0){var migration=new liquibase.integration.spring.SpringLiquibase();migration.setDataSource(jdbc.getDataSource());migration.setChangeLog(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/133-user-auth-credential-and-scope-policy-ddl.yaml").toUri().toString());migration.afterPropertiesSet();}
   if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user_auth_credential' AND column_name='realm_key'",Integer.class)==0){
    String source=Files.readString(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/408-native-credential-realm.yaml"));var statements=java.util.regex.Pattern.compile("ALTER TABLE user_auth_credential[\\s\\S]*?;").matcher(source);int count=0;while(statements.find()){jdbc.execute(statements.group());count++;}if(count!=2)throw new IllegalStateException("Actual native material DDL required");
   }
  }catch(Exception failure){throw new IllegalStateException("Owned actual native material schema failed",failure);}
 }
 private static boolean enabled(Object value){return Boolean.TRUE.equals(value)||value instanceof Number number&&number.intValue()==1;}
 private static Instant instant(Object value){return value instanceof LocalDateTime local?local.toInstant(ZoneOffset.UTC):((java.sql.Timestamp)value).toLocalDateTime().toInstant(ZoneOffset.UTC);}
}
