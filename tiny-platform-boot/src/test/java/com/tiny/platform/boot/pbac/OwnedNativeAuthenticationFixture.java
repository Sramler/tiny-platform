package com.tiny.platform.boot.pbac;

import com.tiny.platform.core.oauth.security.TokenSecurityStateService;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.nio.file.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import liquibase.integration.spring.SpringLiquibase;

/** Explicit original trusted issuer for owned integration fixtures, never a Worker proof reconstruction. */
public final class OwnedNativeAuthenticationFixture {
    private OwnedNativeAuthenticationFixture() {}
    public static void installActualCredentialSchema(JdbcTemplate jdbc){
        Path root=Path.of("").toAbsolutePath();
        while(root!=null&&!Files.exists(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/133-user-auth-credential-and-scope-policy-ddl.yaml")))root=root.getParent();
        if(root==null)throw new IllegalStateException("Actual credential migration repository required");
        for(String name:List.of("025b-create-oauth2-authorization-tables.yaml","133-user-auth-credential-and-scope-policy-ddl.yaml","408-native-credential-realm.yaml")){
            Path source=root.resolve("tiny-platform-boot/src/main/resources/db/changelog/"+name);
            if(!Files.exists(source))throw new IllegalStateException("Actual native credential migration required: "+name);
            try{var migration=new SpringLiquibase();migration.setDataSource(jdbc.getDataSource());migration.setChangeLog(source.toUri().toString());migration.afterPropertiesSet();}
            catch(Exception failure){throw new IllegalStateException("Actual owned credential migration failed",failure);}
        }
    }
    public static VerifiedCredentialContext.Snapshot originalIssuer(JdbcTemplate jdbc,long actor,Long tenant,
            Clock clock,Set<String> verifiedFactorAuthorities,Instant finiteUntil){
        return originalIssuer(jdbc,actor,tenant,clock,verifiedFactorAuthorities,finiteUntil,false);
    }

    public static VerifiedCredentialContext.Snapshot accountOriginalIssuer(JdbcTemplate jdbc,long actor,Long tenant,
            Clock clock,Set<String> verifiedFactorAuthorities,Instant finiteUntil){
        return originalIssuer(jdbc,actor,tenant,clock,verifiedFactorAuthorities,finiteUntil,true);
    }

    private static VerifiedCredentialContext.Snapshot originalIssuer(JdbcTemplate jdbc,long actor,Long tenant,
            Clock clock,Set<String> verifiedFactorAuthorities,Instant finiteUntil,boolean accountCredentials){
        Instant requestedAt=clock.instant();
        if(actor<=0||finiteUntil==null||!requestedAt.isBefore(finiteUntil)||finiteUntil.isAfter(requestedAt.plusSeconds(1800))
                ||verifiedFactorAuthorities.isEmpty()||!Set.of("FACTOR_PASSWORD","FACTOR_TOTP").containsAll(verifiedFactorAuthorities))
            throw new IllegalArgumentException("Explicit bounded original owned authentication required");
        String scope=tenant==null?"PLATFORM":"TENANT";String key=tenant==null?"PLATFORM":"TENANT:"+tenant;
        var state=new TokenSecurityStateService(new NamedParameterJdbcTemplate(jdbc.getDataSource())).resolveEffectiveState(actor,tenant,scope,tenant);
        var strong=jdbc.queryForList("SELECT scope_type,token_version,token_not_before FROM user_token_security_state WHERE user_id=? AND ((scope_type='GLOBAL' AND normalized_tenant_id=0 AND normalized_scope_id=0) OR (scope_type=? AND normalized_tenant_id=? AND normalized_scope_id=?)) ORDER BY scope_type",actor,scope,tenant==null?0:tenant,tenant==null?0:tenant);
        if(strong.size()!=2)throw new IllegalStateException("Original issuer requires actual global and exact strong rows");
        var global=strong.stream().filter(row->"GLOBAL".equals(row.get("scope_type"))).findFirst().orElseThrow();
        var scoped=strong.stream().filter(row->scope.equals(row.get("scope_type"))).findFirst().orElseThrow();
        // The explicit trusted test issuer verifies after initializing and sampling strong state.
        // Never backdate the factor to the time before these rows existed.
        Instant now=clock.instant();
        var origin=new CredentialRealmProof.VerificationOrigin(global.get("token_version").toString(),instant(global.get("token_not_before")),scope,tenant,tenant,scoped.get("token_version").toString(),instant(scoped.get("token_not_before")));
        if(jdbc.queryForObject("SELECT COUNT(*) FROM user_scope_profile WHERE user_id=? AND BINARY scope_key=BINARY ?",Integer.class,actor,key)==0)
            jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name) VALUES(?,?,?,?)",actor,scope,tenant,"Owned native actor "+actor);
        var factors=new ArrayList<CredentialRealmProof>();
        String realmKey=accountCredentials?"GLOBAL":key;
        Long realmTenant=accountCredentials?null:tenant;
        for(String factor:new TreeSet<>(verifiedFactorAuthorities)){
            String method=factor.substring("FACTOR_".length());
            var material=jdbc.queryForList("SELECT id,credential_generation FROM user_auth_credential WHERE user_id=? AND authentication_provider='LOCAL' AND authentication_type=? AND BINARY realm_key=BINARY ?",actor,method,realmKey);
            if(material.isEmpty()){
                jdbc.update("INSERT INTO user_auth_credential(user_id,authentication_provider,authentication_type,authentication_configuration,realm_type,realm_scope_id,credential_generation,last_verified_at) VALUES(?,'LOCAL',?,?,?, ?,1,?)",actor,method,"TOTP".equals(method)?"{\"activated\":true,\"secretKey\":\"JBSWY3DPEHPK3PXP\"}":"{}",accountCredentials?"GLOBAL":scope,realmTenant,LocalDateTime.ofInstant(now,ZoneOffset.UTC));
                material=jdbc.queryForList("SELECT id,credential_generation FROM user_auth_credential WHERE user_id=? AND authentication_provider='LOCAL' AND authentication_type=? AND BINARY realm_key=BINARY ?",actor,method,realmKey);
            }
            if(material.size()!=1)throw new IllegalStateException("Exact original material required");
            long credential=((Number)material.getFirst().get("id")).longValue();
            if(!accountCredentials){
                var policy=jdbc.queryForList("SELECT is_method_enabled FROM user_auth_scope_policy WHERE credential_id=? AND BINARY scope_key=BINARY ?",credential,key);
                if(policy.isEmpty())jdbc.update("INSERT INTO user_auth_scope_policy(credential_id,scope_type,scope_id,scope_key,is_method_enabled) VALUES(?,?,?,?,TRUE)",credential,scope,tenant,key);
                else if(policy.size()!=1||!enabled(policy.getFirst().get("is_method_enabled")))throw new IllegalStateException("Fixture cannot reenable an existing revoked method");
            }
            var realm=accountCredentials?CredentialRealmProof.Kind.GLOBAL:CredentialRealmProof.Kind.valueOf(scope);
            factors.add(new CredentialRealmProof(actor,credential,((Number)material.getFirst().get("credential_generation")).longValue(),new CredentialRealmProof.Realm(realm,realmTenant),factor,now,origin));
        }
        return new VerifiedCredentialContext.Snapshot(actor,tenant,scope,tenant,state.tokenSecurityVersion(),state.tokenNotBefore().toInstant(ZoneOffset.UTC),finiteUntil,finiteUntil,factors,VerifiedCredentialContext.Kind.REQUEST);
    }
    private static boolean enabled(Object value){return Boolean.TRUE.equals(value)||value instanceof Number number&&number.intValue()==1;}
    private static Instant instant(Object value){return value instanceof LocalDateTime local?local.toInstant(ZoneOffset.UTC):((Timestamp)value).toLocalDateTime().toInstant(ZoneOffset.UTC);}
}
