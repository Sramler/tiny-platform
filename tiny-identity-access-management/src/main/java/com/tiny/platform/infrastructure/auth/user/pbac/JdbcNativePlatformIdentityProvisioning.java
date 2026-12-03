package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import tools.jackson.databind.ObjectMapper;

/** New unprivileged identity only. No same-name adoption, global identity editing, role or assignment creation. */
final class JdbcNativePlatformIdentityProvisioning {
    record Mutation(long actor,UUID commandId,NativeIdentityCommands.View result,String payloadSha256){}
    private final JdbcTemplate jdbc;private final NativeIdentityAuthority authority;
    private final Function<String,String> encode;private final BiPredicate<String,String> matches;private final Consumer<Mutation> audit;
    JdbcNativePlatformIdentityProvisioning(DataSource source,NativeIdentityAuthority authority,Function<String,String> encode,BiPredicate<String,String> matches,Consumer<Mutation> audit){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.authority=Objects.requireNonNull(authority);this.encode=Objects.requireNonNull(encode);this.matches=Objects.requireNonNull(matches);this.audit=Objects.requireNonNull(audit);}
    NativeIdentityCommands.View provision(NativeIdentityCommands.Provision command){
        Objects.requireNonNull(command);Objects.requireNonNull(command.commandId());Objects.requireNonNull(command.profile());
        if(command.profile().displayName()!=null && command.profile().displayName().length()>64)throw new IllegalArgumentException("Platform display name exceeds budget");
        new NativeIdentityCommands.Definition(command.username(),command.userCode(),true,true,true,true);
        if(command.initialPassword()==null||command.initialPassword().length()<12||command.initialPassword().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72||command.initialPassword().chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Bounded initial password required");
        String payload=JdbcNativeIdentityProfiles.digest(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.platform.provision")).action()),command.username(),command.userCode(),command.profile().displayName(),command.profile().email(),command.profile().phone());
        return authority.execute(Set.of(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.platform.provision")).action())),c->{c.requirePlatform();
            String key="PLATFORM";
            var receipts=jdbc.queryForList("SELECT subject_id,scope_type,scope_key,operation_kind,target_user_id,payload_sha256,result_revision,result_credential_id,result_credential_generation FROM pbac_identity_command_receipt WHERE command_id=? FOR UPDATE",command.commandId().toString());
            if(!receipts.isEmpty()){
                var r=receipts.getFirst();if(!r.get("subject_id").toString().equals(Long.toString(c.actor))||!"PLATFORM".equals(r.get("scope_type"))||!key.equals(r.get("scope_key"))||!((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.platform.provision")).action()).equals(r.get("operation_kind"))||!payload.equals(r.get("payload_sha256")))throw JdbcNativeIdentityProfiles.conflict();
                long user=Long.parseLong(r.get("target_user_id").toString());var result=load(c,user,command);
                var credentials=jdbc.queryForList("SELECT id,credential_generation,JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.password')) encoded FROM user_auth_credential WHERE user_id=? AND realm_key=? AND authentication_provider='LOCAL' AND authentication_type='PASSWORD' FOR UPDATE",user,"GLOBAL");
                if(!r.get("result_revision").toString().equals(result.revision())||credentials.size()!=1||!r.get("result_credential_id").toString().equals(credentials.getFirst().get("id").toString())||!r.get("result_credential_generation").toString().equals(credentials.getFirst().get("credential_generation").toString())||!(credentials.getFirst().get("encoded") instanceof String encoded)||!matches.test(command.initialPassword(),encoded))throw JdbcNativeIdentityProfiles.conflict();
                decide(c,command,"ACTIVE",result.revision());return result;
            }
            decide(c,command,"ABSENT","1");
            if(!jdbc.queryForList("SELECT id FROM `user` WHERE username=? OR user_code=? FOR UPDATE",command.username(),command.userCode()).isEmpty())throw JdbcNativeIdentityProfiles.conflict();
            long user=insert("INSERT INTO `user`(username,user_code,enabled,account_non_expired,account_non_locked,credentials_non_expired,identity_revision,failed_login_count) VALUES(?,?,TRUE,TRUE,TRUE,TRUE,1,0)",command.username(),command.userCode());
            jdbc.update("INSERT INTO platform_user_profile(user_id,status,display_name,created_at,updated_at) VALUES(?,'ACTIVE',?,UTC_TIMESTAMP(),UTC_TIMESTAMP())",user,command.profile().displayName());
            jdbc.update("INSERT INTO user_scope_profile(user_id,scope_type,tenant_id,display_name,email,phone,revision) VALUES(?,'PLATFORM',NULL,?,?,?,1)",user,command.profile().displayName(),command.profile().email(),command.profile().phone());
            String encoded=Objects.requireNonNull(encode.apply(command.initialPassword()));if(encoded.isBlank()||encoded.equals(command.initialPassword()))throw new IllegalStateException("Configured password encoder required");
            long credential=insert("INSERT INTO user_auth_credential(user_id,authentication_provider,authentication_type,authentication_configuration,realm_type,realm_scope_id,credential_generation) VALUES(?,'LOCAL','PASSWORD',?,'GLOBAL',NULL,1)",user,new ObjectMapper().writeValueAsString(Map.of("password",encoded)));
            var result=load(c,user,command);decide(c,command,"ACTIVE",result.revision());
            jdbc.update("INSERT INTO pbac_identity_command_receipt(command_id,subject_id,scope_type,scope_key,operation_kind,target_user_id,payload_sha256,result_revision,result_credential_id,result_credential_generation) VALUES(?,?,'PLATFORM',?,?,?,?,1,?,1)",command.commandId().toString(),c.actor,key,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.platform.provision")).action()),user,payload,credential);
            audit.accept(new Mutation(c.actor,command.commandId(),result,payload));return result;
        });
    }
    private NativeIdentityCommands.View load(NativeIdentityAuthority.Context c,long user,NativeIdentityCommands.Provision expected){var rows=jdbc.query("SELECT CAST(sp.revision AS CHAR),sp.display_name,sp.email,sp.phone FROM `user` u JOIN user_scope_profile sp ON sp.user_id=u.id AND sp.scope_type='PLATFORM' AND sp.tenant_id IS NULL JOIN platform_user_profile m ON m.user_id=u.id WHERE u.deleted_at IS NULL AND u.id=? AND u.username=? AND u.user_code=? AND m.status='ACTIVE' FOR UPDATE",(rs,n)->new NativeIdentityCommands.View(Long.toString(user),rs.getString(1),new NativeIdentityCommands.Profile(rs.getString(2),rs.getString(3),rs.getString(4))),user,expected.username(),expected.userCode());if(rows.size()!=1||!rows.getFirst().profile().equals(expected.profile()))throw JdbcNativeIdentityProfiles.conflict();return rows.getFirst();}
    private void decide(NativeIdentityAuthority.Context c,NativeIdentityCommands.Provision command,String membership,String revision){var profile=command.profile();String planned="new:"+command.userCode();c.decide(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.platform.provision")).action()),planned,Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(planned),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")),new PolicyModel.Flag(false),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus")),new PolicyModel.Text(membership),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text("ABSENT"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedRevision")),new PolicyModel.Text(revision),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialRealm")),new PolicyModel.Text("GLOBAL"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialGeneration")),new PolicyModel.Text("0"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedCredentialGeneration")),new PolicyModel.Text("1"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDefinitionSha256")),new PolicyModel.Text(JdbcNativeIdentityProfiles.digest(command.username(),command.userCode(),profile.displayName(),profile.email(),profile.phone()))));}
    private long insert(String sql,Object...values){var keys=new GeneratedKeyHolder();if(jdbc.update(connection->{var s=connection.prepareStatement(sql,java.sql.Statement.RETURN_GENERATED_KEYS);for(int n=0;n<values.length;n++)s.setObject(n+1,values[n]);return s;},keys)!=1||keys.getKey()==null)throw new IllegalStateException("Native provisioning insert failed");return keys.getKey().longValue();}
}
