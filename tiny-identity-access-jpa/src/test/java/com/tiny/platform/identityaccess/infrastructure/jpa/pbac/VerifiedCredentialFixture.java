package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.domain.security.TokenSecurityStates;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import org.springframework.jdbc.core.JdbcTemplate;

/** Owned tests use the real183 schema and an explicit original, trusted authentication stamp. */
final class VerifiedCredentialFixture {
    private VerifiedCredentialFixture(){}
    static void createActual183(JdbcTemplate jdbc) {
        try {
            Path root=Path.of("").toAbsolutePath();
            while(root!=null && !Files.exists(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/183-user-token-security-state.yaml")))root=root.getParent();
            if(root==null)throw new IllegalStateException("Actual183 migration required");
            String source=Files.readString(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/183-user-token-security-state.yaml"));
            String sql=source.substring(source.indexOf("CREATE TABLE `user_token_security_state`"));
            jdbc.execute(sql.substring(0,sql.lastIndexOf(';')+1));
        } catch(java.io.IOException failure){throw new IllegalStateException(failure);}
    }
    static VerifiedCredentialContext.Scope originalRequest(JdbcTemplate jdbc,long actor,Long tenant) {
        String scope=tenant==null?"PLATFORM":"TENANT";
        installOriginalMaterialSchema(jdbc);
        jdbc.update("INSERT INTO user_token_security_state(user_id,tenant_id,scope_type,scope_id) VALUES(?,NULL,'GLOBAL',NULL),(?,?,?,?)",actor,actor,tenant,scope,tenant);
        jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name) VALUES(?,?,?,?)",actor,scope,tenant,"Owned test actor");
        long credential=actor*10+1;
        jdbc.update("INSERT INTO user_auth_credential(id,user_id,authentication_provider,authentication_type,authentication_configuration,realm_type,realm_scope_id,credential_generation) VALUES(?,?,'LOCAL','PASSWORD','{}',?,?,1)",credential,actor,scope,tenant);
        jdbc.update("INSERT INTO user_auth_scope_policy(credential_id,scope_type,scope_id,scope_key,is_method_enabled) VALUES(?,?,?,?,TRUE)",credential,scope,tenant,tenant==null?"PLATFORM":"TENANT:"+tenant);
        var epoch=LocalDateTime.of(1970,1,1,0,0);
        var original=TokenSecurityStates.effective(actor,tenant,scope,tenant,1,1,epoch,epoch);
        var now=Instant.now();var proof=new CredentialRealmProof(actor,credential,1,
            new CredentialRealmProof.Realm(tenant==null?CredentialRealmProof.Kind.PLATFORM:CredentialRealmProof.Kind.TENANT,tenant),"FACTOR_PASSWORD",now,
            new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,scope,tenant,tenant,"1",Instant.EPOCH));
        return VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(actor,tenant,scope,tenant,
                original.tokenSecurityVersion(),Instant.EPOCH,now.plusSeconds(1800),now.plusSeconds(1800),List.of(proof),VerifiedCredentialContext.Kind.REQUEST));
    }
    /** Contract fixtures use exact production DDL; full migration conversion is separately exercised by full-master startup. */
    private static void installOriginalMaterialSchema(JdbcTemplate jdbc){
        try{
            Path root=Path.of("").toAbsolutePath();while(root!=null&&!Files.exists(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/133-user-auth-credential-and-scope-policy-ddl.yaml")))root=root.getParent();
            if(root==null)throw new IllegalStateException("Actual credential migrations required");
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='user_auth_credential'",Integer.class)==0){var migration=new liquibase.integration.spring.SpringLiquibase();migration.setDataSource(jdbc.getDataSource());migration.setChangeLog(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/133-user-auth-credential-and-scope-policy-ddl.yaml").toUri().toString());migration.afterPropertiesSet();}
            String nativeSource=Files.readString(root.resolve("tiny-platform-boot/src/main/resources/db/changelog/408-native-credential-realm.yaml"));
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='user_auth_credential' AND column_name='realm_key'",Integer.class)==0){
                var alters=java.util.regex.Pattern.compile("ALTER TABLE user_auth_credential[\\s\\S]*?;").matcher(nativeSource);
                int count=0;while(alters.find()){jdbc.execute(alters.group());count++;}if(count!=2)throw new IllegalStateException("Actual native realm material DDL required");
            }
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='user_scope_profile'",Integer.class)==0){
                int begin=nativeSource.indexOf("CREATE TABLE user_scope_profile");if(begin<0)throw new IllegalStateException("Actual native scope profile DDL required");int end=nativeSource.indexOf(';',begin);jdbc.execute(nativeSource.substring(begin,end+1));
            }
        }catch(Exception failure){throw new IllegalStateException("Owned original material schema failed",failure);}
    }
}
