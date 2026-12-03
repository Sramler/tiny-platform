package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;

/** Shared definition governance never creates membership/profile/credentials/grants. */
final class JdbcNativeGlobalIdentities {
    record Mutation(long actor,UUID commandId,NativeIdentityCommands.GlobalView before,NativeIdentityCommands.GlobalView after,String payloadSha256){}
    private final JdbcTemplate jdbc;private final NativeIdentityAuthority authority;private final Consumer<Mutation> audit;private final BiConsumer<Long,Long> invalidateGlobal;
    JdbcNativeGlobalIdentities(DataSource source,NativeIdentityAuthority authority,Consumer<Mutation> audit,BiConsumer<Long,Long> invalidateGlobal){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.authority=Objects.requireNonNull(authority);this.audit=Objects.requireNonNull(audit);this.invalidateGlobal=Objects.requireNonNull(invalidateGlobal);}
    NativeIdentityCommands.GlobalView read(long user){JdbcNativeIdentityProfiles.positive(user);return authority.execute(Set.of(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.read")).action())),c->{c.requirePlatform();var value=load(user);decide(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.read")).action()),value,value.definition(),value.revision());return new NativeIdentityCommands.GlobalView(value.userId(),value.revision(),value.definition(),value.builtin(),value.deleted(),c.editPresentation(value));});}
    NativeIdentityCommands.GlobalView readForEdit(long user) {
        JdbcNativeIdentityProfiles.positive(user);
        String action=authority.operationRegistry().requireExecutionPoints(Set.of("identity.global.edit-read")).action();
        return authority.execute(Set.of(action),c->{
            c.requirePlatform();var value=load(user);
            if(value.deleted())throw NativeIdentityAuthority.denied();
            // The edit form has no proposed command yet. Never manufacture proposed hashes/revisions.
            c.decide(action,value.userId(),presentationFacts(value,c.actor),"identity.global.edit-read");
            return new NativeIdentityCommands.GlobalView(value.userId(),value.revision(),value.definition(),value.builtin(),value.deleted(),c.editPresentation(value));
        });
    }
    NativeIdentityCommands.GlobalView create(UUID commandId,NativeIdentityCommands.Definition definition){
        Objects.requireNonNull(commandId);Objects.requireNonNull(definition);String payload=hashDefinition("create",null,"ABSENT",definition);
        return authority.execute(Set.of(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.create")).action())),c->{c.requirePlatform();
            var receipt=receipt(c,commandId,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.create")).action()),payload,null);
            if(receipt!=null){var current=load(Long.parseLong(receipt.get("target_user_id").toString()));if(!current.revision().equals(receipt.get("result_revision").toString())||!current.definition().equals(definition))throw JdbcNativeIdentityProfiles.conflict();decide(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.create")).action()),current,definition,current.revision());return current;}
            var before=new NativeIdentityCommands.GlobalView("new:"+definition.userCode(),"ABSENT",null,false);decide(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.create")).action()),before,definition,"1");
            if(!jdbc.queryForList("SELECT id FROM `user` WHERE username=? OR user_code=? FOR UPDATE",definition.username(),definition.userCode()).isEmpty())throw JdbcNativeIdentityProfiles.conflict();
            var keys=new GeneratedKeyHolder();if(jdbc.update(connection->{var statement=connection.prepareStatement("INSERT INTO `user`(username,user_code,enabled,account_non_expired,account_non_locked,credentials_non_expired,identity_revision,failed_login_count) VALUES(?,?,?,?,?,?,1,0)",java.sql.Statement.RETURN_GENERATED_KEYS);statement.setString(1,definition.username());statement.setString(2,definition.userCode());statement.setBoolean(3,definition.enabled());statement.setBoolean(4,definition.accountNonExpired());statement.setBoolean(5,definition.accountNonLocked());statement.setBoolean(6,definition.credentialsNonExpired());return statement;},keys)!=1||keys.getKey()==null)throw new IllegalStateException("Native identity insert failed");
            var after=load(keys.getKey().longValue());decide(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.create")).action()),before,after.definition(),after.revision());save(c,commandId,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.create")).action()),payload,after);
            audit.accept(new Mutation(c.actor,commandId,null,after,payload));return after;
        });
    }
    NativeIdentityCommands.GlobalView update(NativeIdentityCommands.GlobalUpdate command){
        Objects.requireNonNull(command);Objects.requireNonNull(command.commandId());Objects.requireNonNull(command.definition());JdbcNativeIdentityProfiles.positive(command.userId());long revision=JdbcNativeIdentityProfiles.revision(command.expectedRevision());
        String payload=hashDefinition("update",command.userId(),command.expectedRevision(),command.definition());
        return authority.execute(Set.of(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.update")).action())),c->{c.requirePlatform();var before=load(command.userId());if(before.deleted())throw JdbcNativeIdentityProfiles.conflict();
            var receipt=receipt(c,command.commandId(),((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.update")).action()),payload,command.userId());
            if(receipt!=null){if(!before.revision().equals(receipt.get("result_revision").toString())||!before.definition().equals(command.definition()))throw JdbcNativeIdentityProfiles.conflict();decide(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.update")).action()),before,command.definition(),before.revision(),"identity.global.update");return before;}
            if(!before.revision().equals(command.expectedRevision())||!before.definition().userCode().equals(command.definition().userCode()))throw JdbcNativeIdentityProfiles.conflict();
            var definition=command.definition();decide(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.update")).action()),before,definition,Long.toString(Math.addExact(revision,1)),"identity.global.update");
            requireMutableUsername(before,definition);
            if(jdbc.update("UPDATE `user` SET username=?,enabled=?,account_non_expired=?,account_non_locked=?,credentials_non_expired=?,identity_revision=identity_revision+1,update_time=UTC_TIMESTAMP(6) WHERE id=? AND identity_revision=?",definition.username(),definition.enabled(),definition.accountNonExpired(),definition.accountNonLocked(),definition.credentialsNonExpired(),command.userId(),revision)!=1)throw JdbcNativeIdentityProfiles.conflict();
            var after=load(command.userId());decide(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.update")).action()),before,after.definition(),after.revision(),"identity.global.update");
            if(!before.definition().equals(after.definition()))invalidateGlobal.accept(command.userId(),c.actor);
            save(c,command.commandId(),((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.update")).action()),payload,after);audit.accept(new Mutation(c.actor,command.commandId(),before,after,payload));return after;
        });
    }
    NativeIdentityCommands.GlobalView delete(NativeIdentityCommands.GlobalDelete command) {
        Objects.requireNonNull(command);Objects.requireNonNull(command.commandId());
        JdbcNativeIdentityProfiles.positive(command.userId());
        long revision=JdbcNativeIdentityProfiles.revision(command.expectedRevision());
        String payload=JdbcNativeIdentityProfiles.digest("global-soft-delete",Long.toString(command.userId()),command.expectedRevision());
        return authority.execute(Set.of(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.read")).action()),((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.delete")).action())),c->{
            c.requirePlatform();
            var before=load(command.userId());
            requireDeletableTarget(before,c.actor);
            decide(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.read")).action()),before,before.definition(),before.revision());
            var receipt=receipt(c,command.commandId(),((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.delete")).action()),payload,command.userId());
            if(receipt!=null){
                if(!before.deleted()||!before.revision().equals(receipt.get("result_revision").toString()))throw JdbcNativeIdentityProfiles.conflict();
                decide(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.delete")).action()),before,before.definition(),before.revision());return before;
            }
            if(before.deleted()||!before.revision().equals(command.expectedRevision()))throw JdbcNativeIdentityProfiles.conflict();
            var proposed=new NativeIdentityCommands.Definition(before.definition().username(),before.definition().userCode(),false,false,false,false);
            decide(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.delete")).action()),before,proposed,Long.toString(Math.addExact(revision,1)));
            if(jdbc.update("UPDATE `user` SET deleted_at=UTC_TIMESTAMP(6),enabled=0,account_non_expired=0,account_non_locked=0,credentials_non_expired=0,identity_revision=identity_revision+1,update_time=UTC_TIMESTAMP(6) WHERE id=? AND identity_revision=? AND deleted_at IS NULL AND builtin=0",command.userId(),revision)!=1)throw JdbcNativeIdentityProfiles.conflict();
            invalidateGlobal.accept(command.userId(),c.actor);
            var after=load(command.userId());
            decide(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.delete")).action()),before,after.definition(),after.revision());
            save(c,command.commandId(),((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.delete")).action()),payload,after);
            audit.accept(new Mutation(c.actor,command.commandId(),before,after,payload));return after;
        });
    }
    static Map<PolicyModel.Attribute,PolicyModel.Value> presentationFacts(NativeIdentityCommands.GlobalView target,long actor){
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(target.userId()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")),new PolicyModel.Flag(target.userId().equals(Long.toString(actor))));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetBuiltin")),new PolicyModel.Flag(target.builtin()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")),new PolicyModel.Flag(target.definition().enabled()));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus")),new PolicyModel.Text("NOT_APPLICABLE"));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text(target.revision()));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"definitionSha256")),new PolicyModel.Text(hashDefinition("definition",null,null,target.definition())));return facts;
    }
    static NativeIdentityCommands.EditPresentation editPresentation(NativeIdentityCommands.GlobalView target,com.tiny.platform.accesscontrol.domain.pbac.NavigationDependencyProjection.State state){
        if(target.deleted()||state==com.tiny.platform.accesscontrol.domain.pbac.NavigationDependencyProjection.State.NO_SOURCE||state==com.tiny.platform.accesscontrol.domain.pbac.NavigationDependencyProjection.State.POLICY_DENIED)return NativeIdentityCommands.EditPresentation.unavailable();
        var fields=new HashSet<>(Set.of("enabled","accountNonExpired","accountNonLocked","credentialsNonExpired"));if(!target.builtin())fields.add("username");
        return new NativeIdentityCommands.EditPresentation(state==com.tiny.platform.accesscontrol.domain.pbac.NavigationDependencyProjection.State.PRESENT?"AVAILABLE":"CONDITIONAL",fields);
    }
    static void requireDeletableTarget(NativeIdentityCommands.GlobalView target,long actor) {
        if(target.builtin()||target.userId().equals(Long.toString(actor)))throw NativeIdentityAuthority.denied();
    }
    static void requireMutableUsername(NativeIdentityCommands.GlobalView before,NativeIdentityCommands.Definition proposed) {
        if(before.builtin() && !before.definition().username().equals(proposed.username()))
            throw com.tiny.platform.infrastructure.core.exception.exception.BusinessException.validationError("内置用户不能修改用户名");
    }
    private NativeIdentityCommands.GlobalView load(long user){var rows=jdbc.query("SELECT CAST(identity_revision AS CHAR),username,user_code,enabled,account_non_expired,account_non_locked,credentials_non_expired,builtin,deleted_at FROM `user` WHERE id=? FOR UPDATE",(rs,n)->new NativeIdentityCommands.GlobalView(Long.toString(user),rs.getString(1),new NativeIdentityCommands.Definition(rs.getString(2),rs.getString(3),rs.getBoolean(4),rs.getBoolean(5),rs.getBoolean(6),rs.getBoolean(7)),rs.getBoolean(8),rs.getTimestamp(9)!=null),user);if(rows.size()!=1)throw NativeIdentityAuthority.denied();return rows.getFirst();}
    private Map<String,Object> receipt(NativeIdentityAuthority.Context c,UUID command,String action,String payload,Long target){var rows=jdbc.queryForList("SELECT subject_id,scope_type,scope_key,operation_kind,target_user_id,payload_sha256,result_revision FROM pbac_identity_command_receipt WHERE command_id=? FOR UPDATE",command.toString());if(rows.isEmpty())return null;var value=rows.getFirst();if(!value.get("subject_id").toString().equals(Long.toString(c.actor))||!"PLATFORM".equals(value.get("scope_type"))||!"PLATFORM".equals(value.get("scope_key"))||!action.equals(value.get("operation_kind"))||!payload.equals(value.get("payload_sha256"))||target!=null&&!target.toString().equals(value.get("target_user_id").toString()))throw JdbcNativeIdentityProfiles.conflict();return value;}
    private void save(NativeIdentityAuthority.Context c,UUID command,String action,String payload,NativeIdentityCommands.GlobalView after){jdbc.update("INSERT INTO pbac_identity_command_receipt(command_id,subject_id,scope_type,scope_key,operation_kind,target_user_id,payload_sha256,result_revision) VALUES(?,?,'PLATFORM','PLATFORM',?,?,?,?)",command.toString(),c.actor,action,Long.parseLong(after.userId()),payload,Long.parseLong(after.revision()));}
    private void decide(NativeIdentityAuthority.Context c,String action,NativeIdentityCommands.GlobalView before,NativeIdentityCommands.Definition proposed,String proposedRevision){decide(c,action,before,proposed,proposedRevision,null);}
    private void decide(NativeIdentityAuthority.Context c,String action,NativeIdentityCommands.GlobalView before,NativeIdentityCommands.Definition proposed,String proposedRevision,String point){c.decide(action,before.userId(),Map.of((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetBuiltin")),new PolicyModel.Flag(before.builtin()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")),new PolicyModel.Flag(before.definition()!=null&&before.definition().enabled()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(before.userId()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")),new PolicyModel.Flag(before.userId().equals(Long.toString(c.actor))),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus")),new PolicyModel.Text("NOT_APPLICABLE"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text(before.revision()),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedRevision")),new PolicyModel.Text(proposedRevision),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"definitionSha256")),new PolicyModel.Text(before.definition()==null?"ABSENT":hashDefinition("definition",null,null,before.definition())),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDefinitionSha256")),new PolicyModel.Text(hashDefinition("definition",null,null,proposed))),point);}
    static String hashDefinition(String action,Long user,String revision,NativeIdentityCommands.Definition d){return JdbcNativeIdentityProfiles.digest(action,user==null?null:user.toString(),revision,d.username(),d.userCode(),Boolean.toString(d.enabled()),Boolean.toString(d.accountNonExpired()),Boolean.toString(d.accountNonLocked()),Boolean.toString(d.credentialsNonExpired()));}
}
