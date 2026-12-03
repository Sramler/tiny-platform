package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Scope-owned contacts only: no shared user/credential, membership or role mutation. */
final class JdbcNativeIdentityProfiles {
    record Mutation(long actor,String scopeType,Long tenant,UUID commandId,NativeIdentityCommands.View before,NativeIdentityCommands.View after,String payloadSha256){}
    private final JdbcTemplate jdbc;private final NativeIdentityAuthority authority;private final Consumer<Mutation> audit;
    JdbcNativeIdentityProfiles(DataSource source,NativeIdentityAuthority authority,Consumer<Mutation> audit){jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.authority=Objects.requireNonNull(authority);this.audit=Objects.requireNonNull(audit);}
    NativeIdentityCommands.View readTenant(long user) {
        return readTenant(user,"identity.tenant.profile.read",false);
    }
    NativeIdentityCommands.View readTenantForEdit(long user) {
        return readTenant(user,"identity.tenant.profile.update",true);
    }
    private NativeIdentityCommands.View readTenant(long user,String point,boolean forEdit) {
        positive(user);
        String action=authority.operationRegistry().requireExecutionPoints(Set.of(point)).action();
        return authority.execute(Set.of(action),c->{
            c.requireTenant();
            var value=load(c,user,false);
            if(forEdit) c.decide(action,value.userId(),currentFacts(c,value),point);
            else decide(c,action,value,value.profile());
            return value;
        });
    }
    NativeIdentityCommands.View readOwn(){String action=selfAction(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.self.profile.read")).action()),((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.platform.self.profile.read")).action()));return authority.execute(Set.of(action),c->{var value=load(c,c.actor,false);decide(c,action,value,value.profile());return value;});}
    NativeIdentityCommands.View updateTenant(NativeIdentityCommands.ProfileUpdate command){Objects.requireNonNull(command);return write(command.commandId(),command.userId(),command.expectedRevision(),command.profile(),false);}
    NativeIdentityCommands.View updateOwn(UUID commandId,String expected,NativeIdentityCommands.Profile profile){return write(commandId,null,expected,profile,true);}
    private NativeIdentityCommands.View write(UUID commandId,Long user,String expected,NativeIdentityCommands.Profile profile,boolean self){
        Objects.requireNonNull(commandId);Objects.requireNonNull(profile);long revision=revision(expected);
        String action=self?selfAction(authority.operationRegistry().requireExecutionPoints(Set.of("identity.self.profile.update")).action(),
                authority.operationRegistry().requireExecutionPoints(Set.of("identity.platform.self.profile.update")).action())
                :authority.operationRegistry().requireExecutionPoints(Set.of("identity.tenant.profile.update")).action();
        String read=self?selfAction(authority.operationRegistry().requireExecutionPoints(Set.of("identity.self.profile.read")).action(),
                authority.operationRegistry().requireExecutionPoints(Set.of("identity.platform.self.profile.read")).action()):null;
        return authority.execute(self?Set.of(read,action):Set.of(action),c->{
            if(!self){c.requireTenant();positive(Objects.requireNonNull(user));}
            long target=self?c.actor:user;String key=scopeKey(c);var before=load(c,target);
            if(self) decide(c,read,before,before.profile());
            else decide(c,action,before,profile,Long.toString(Math.addExact(revision,1)));
            String digest=digest(action,Long.toString(target),expected,profile.displayName(),profile.email(),profile.phone(),c.authorizationProof());
            var receipts=jdbc.queryForList("SELECT subject_id,scope_type,scope_key,operation_kind,target_user_id,payload_sha256,result_revision FROM pbac_identity_command_receipt WHERE command_id=? FOR UPDATE",commandId.toString());
            if(!receipts.isEmpty()){
                var receipt=receipts.getFirst();if(!receipt.get("subject_id").toString().equals(Long.toString(c.actor))||!receipt.get("scope_type").equals(c.scopeType)||!receipt.get("scope_key").equals(key)||!receipt.get("operation_kind").equals(action)||!receipt.get("target_user_id").toString().equals(Long.toString(target))||!receipt.get("payload_sha256").equals(digest)||!receipt.get("result_revision").toString().equals(before.revision())||!before.profile().equals(profile))throw conflict();
                decide(c,action,before,profile,before.revision());return before;
            }
            if(self) decide(c,action,before,profile,Long.toString(Math.addExact(revision,1)));
            if(!before.revision().equals(expected))throw conflict();
            if(jdbc.update("UPDATE user_scope_profile SET display_name=?,email=?,phone=?,revision=revision+1,updated_at=CURRENT_TIMESTAMP(6) WHERE user_id=? AND BINARY scope_key=BINARY ? AND revision=?",profile.displayName(),profile.email(),profile.phone(),target,key,revision)!=1)throw conflict();
            var after=load(c,target);decide(c,action,before,after.profile(),after.revision());
            jdbc.update("INSERT INTO pbac_identity_command_receipt(command_id,subject_id,scope_type,scope_key,operation_kind,target_user_id,payload_sha256,result_revision) VALUES(?,?,?,?,?,?,?,?)",commandId.toString(),c.actor,c.scopeType,key,action,target,digest,Long.parseLong(after.revision()));
            audit.accept(new Mutation(c.actor,c.scopeType,c.tenant,commandId,before,after,digest));return after;
        });
    }
    private NativeIdentityCommands.View load(NativeIdentityAuthority.Context c,long user){return load(c,user,true);}
    private NativeIdentityCommands.View load(NativeIdentityAuthority.Context c,long user,boolean write){
        positive(user);if(jdbc.queryForList("SELECT id FROM `user` WHERE id=? AND deleted_at IS NULL FOR SHARE",Long.class,user).size()!=1)throw NativeIdentityAuthority.denied();
        if(!"PLATFORM".equals(c.scopeType)){
            if(jdbc.queryForList("SELECT id FROM tenant_user WHERE user_id=? AND tenant_id=? FOR SHARE",Long.class,user,c.tenant).size()!=1)throw NativeIdentityAuthority.denied();
        }else if(user!=c.actor)throw NativeIdentityAuthority.denied();
        var rows=jdbc.query("SELECT CAST(revision AS CHAR),display_name,email,phone FROM user_scope_profile WHERE user_id=? AND BINARY scope_key=BINARY ? "+(write?"FOR UPDATE":"FOR SHARE"),
                (rs,n)->new NativeIdentityCommands.View(Long.toString(user),rs.getString(1),new NativeIdentityCommands.Profile(rs.getString(2),rs.getString(3),rs.getString(4))),user,scopeKey(c));
        if(rows.size()!=1)throw NativeIdentityAuthority.denied();return rows.getFirst();
    }
    private void decide(NativeIdentityAuthority.Context c,String action,NativeIdentityCommands.View view,NativeIdentityCommands.Profile proposed){
        decide(c,action,view,proposed,view.revision());
    }
    private void decide(NativeIdentityAuthority.Context c,String action,NativeIdentityCommands.View view,NativeIdentityCommands.Profile proposed,String proposedRevision){
        var facts=currentFacts(c,view);
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedRevision"),new PolicyModel.Text(proposedRevision));
        facts.put(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDefinitionSha256"),new PolicyModel.Text(profileHash(proposed)));
        c.decide(action,view.userId(),facts);
    }
    private Map<PolicyModel.Attribute,PolicyModel.Value> currentFacts(NativeIdentityAuthority.Context c,NativeIdentityCommands.View view) {
        String membership="PLATFORM".equals(c.scopeType)?"ACTIVE":jdbc.queryForObject("SELECT status FROM tenant_user WHERE user_id=? AND tenant_id=?",String.class,Long.parseLong(view.userId()),c.tenant);
        return new HashMap<>(Map.of(
                new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId"),new PolicyModel.Text(view.userId()),
                new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject"),new PolicyModel.Flag(view.userId().equals(Long.toString(c.actor))),
                new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus"),new PolicyModel.Text(membership),
                new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision"),new PolicyModel.Text(view.revision()),
                new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"definitionSha256"),new PolicyModel.Text(profileHash(view.profile()))));
    }
    private static String profileHash(NativeIdentityCommands.Profile p){return digest(p.displayName(),p.email(),p.phone());}
    private static String scopeKey(NativeIdentityAuthority.Context c){return c.tenant==null?"PLATFORM":"TENANT:"+c.tenant;}
    private static String selfAction(String tenant,String platform){return "PLATFORM".equals(com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeType())?platform:tenant;}
    static long revision(String value){if(value==null||!value.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Canonical positive revision required");return Long.parseLong(value);}
    static void positive(long value){if(value<=0)throw new IllegalArgumentException("Stable positive identity required");}
    static NativeIdentityCommands.Conflict conflict(){return new NativeIdentityCommands.Conflict();}
    static String authorizationProof(List<PolicyModel.Grant> grants,long epoch){
        var sources=grants.stream().map(grant->digest(grant.sourceId(),grant.action(),grant.authorization()==null?null:grant.authorization().id())).distinct().sorted().toList();
        var values=new ArrayList<String>();values.add(Long.toString(epoch));values.addAll(sources);
        return digest(values.toArray(String[]::new));
    }
    static String digest(String...values){try{var bytes=new java.io.ByteArrayOutputStream();var out=new java.io.DataOutputStream(bytes);for(String value:values){if(value==null){out.writeInt(-1);continue;}var buffer=StandardCharsets.UTF_8.newEncoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).encode(java.nio.CharBuffer.wrap(value));byte[] encoded=new byte[buffer.remaining()];buffer.get(encoded);out.writeInt(encoded.length);out.write(encoded);}return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));}catch(Exception failure){throw new IllegalArgumentException("Canonical native identity payload required",failure);}}
}
