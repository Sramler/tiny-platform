package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import tools.jackson.databind.ObjectMapper;

/** Exact realm writes. Disabled policy and material expiry are never silently repaired by password replacement. */
final class JdbcNativeIdentityPasswords {
    record Mutation(long actor,String scopeType,Long tenant,UUID commandId,String action,NativeIdentityCommands.CredentialView before,NativeIdentityCommands.CredentialView after,String payloadSha256){}
    record Invalidation(long target,String realmKey,long actor){}
    private record Material(long id,long generation,String realmKey,String encoded,Instant expiry,Boolean enabled){
        @Override public String toString(){return "Material[REDACTED]";}
    }
    private final JdbcTemplate jdbc;private final NativeIdentityAuthority authority;private final ZoneId zone;
    private final Function<String,String> encode;private final BiPredicate<String,String> matches;
    private final Consumer<Mutation> audit;private final Consumer<Invalidation> invalidate;
    JdbcNativeIdentityPasswords(DataSource source,NativeIdentityAuthority authority,ZoneId zone,Function<String,String> encode,
            BiPredicate<String,String> matches,Consumer<Mutation> audit,Consumer<Invalidation> invalidate){
        jdbc=new JdbcTemplate(source);jdbc.setQueryTimeout(5);this.authority=Objects.requireNonNull(authority);this.zone=Objects.requireNonNull(zone);
        this.encode=Objects.requireNonNull(encode);this.matches=Objects.requireNonNull(matches);this.audit=Objects.requireNonNull(audit);this.invalidate=Objects.requireNonNull(invalidate);
    }
    NativeIdentityCommands.SelfPasswordView readOwn() {
        String readPoint = self("identity.self.password.read", "identity.platform.self.password.read");
        String changePoint = self("identity.self.password.change", "identity.platform.self.password.change");
        String read = authority.operationRegistry().requireExecutionPoint(readPoint).action();
        var view = authority.execute(Set.of(read), c -> {
            member(c, c.actor);
            var material = selected(c, c.actor, false);
            var current = view(c.actor, material.realmKey(), material);
            decide(c, read, current, current.generation());
            return current;
        });
        // Optional eligibility owns its own fence. A missing change grant cannot deny the credential read.
        boolean canChange = false;
        if (matchesOriginalPassword(view)) {
            String change = authority.operationRegistry().requireExecutionPoint(changePoint).action();
            try {
                canChange = authority.execute(Set.of(change), c -> c.canInitiate(changePoint, view.userId(),
                        passwordFacts(c, view, Long.toString(Math.incrementExact(generation(view.generation()))))));
            } catch (org.springframework.security.access.AccessDeniedException unavailable) {
                canChange = false;
            }
        }
        return new NativeIdentityCommands.SelfPasswordView(view, canChange);
    }

    private static boolean matchesOriginalPassword(NativeIdentityCommands.CredentialView view) {
        var proofs = VerifiedCredentialContext.current().originalFactors().stream()
                .filter(factor -> "FACTOR_PASSWORD".equals(factor.factorAuthority())).toList();
        if (proofs.size() != 1 || !"ACTIVE".equals(view.state())) return false;
        var proof = proofs.getFirst();
        return Long.toString(proof.credentialId()).equals(view.credentialId())
                && Long.toString(proof.credentialGeneration()).equals(view.generation())
                && proof.realm().key().equals(view.realmKey());
    }
    void changeOwn(NativeIdentityCommands.PasswordChange command){
        Objects.requireNonNull(command);Objects.requireNonNull(command.commandId());oldSecret(command.oldPassword());NativeIdentityCommands.NewPasswordRules.ACCOUNT_PASSWORD.validate(command.newPassword());long id=JdbcNativeIdentityProfiles.revision(command.expectedCredentialId()),expected=generation(command.expectedCredentialGeneration());
        String read=self(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.self.password.read")).action()),((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.platform.self.password.read")).action())),action=self(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.self.password.change")).action()),((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.platform.self.password.change")).action()));
        authority.execute(Set.of(read,action),c->{member(c,c.actor);var material=selected(c,c.actor);var before=view(c.actor,material.realmKey(),material);decide(c,read,before,before.generation());
            if(!matchesOriginalPassword(before)||material.id()!=id||material.generation()!=expected||material.encoded()==null||!matches.test(command.oldPassword(),material.encoded()))throw NativeIdentityAuthority.denied();
            if(!command.confirmAccountChange())throw new IllegalArgumentException("Explicit account password change confirmation required");
            write(c,action,command.commandId(),c.actor,expected,command.newPassword(),before,material);return true;
        });
    }
    private record ResetTarget(long id,boolean enabled,boolean builtin){}
    NativeIdentityCommands.CredentialView readReset(long user){
        JdbcNativeIdentityProfiles.positive(user);
        return authority.execute(Set.of(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.password.read")).action())),c->{
            var target=resetTarget(c,user);var material=selected(c,user,false);var before=view(user,"GLOBAL",material);
            decideReset(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.password.read")).action()),target,before,before.generation());return before;
        });
    }
    void reset(NativeIdentityCommands.PasswordReset command){
        Objects.requireNonNull(command);Objects.requireNonNull(command.commandId());JdbcNativeIdentityProfiles.positive(command.userId());
        secret(command.newPassword());long id=JdbcNativeIdentityProfiles.revision(command.expectedCredentialId());
        long expected=JdbcNativeIdentityProfiles.revision(command.expectedCredentialGeneration());
        if(!command.confirmAccountChange())throw new IllegalArgumentException("Explicit global account password reset confirmation required");
        authority.execute(Set.of(((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.password.read")).action()),((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.password.reset")).action())),c->{
            var target=resetTarget(c,command.userId());
            var material=selected(c,target.id());var before=view(target.id(),"GLOBAL",material);
            decideReset(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.password.read")).action()),target,before,before.generation());
            if(material.id()!=id)throw JdbcNativeIdentityProfiles.conflict();
            write(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.password.reset")).action()),command.commandId(),target.id(),expected,command.newPassword(),before,material,
                (value,proposed)->decideReset(c,((authority.operationRegistry()).requireExecutionPoints(Set.of("identity.global.password.reset")).action()),target,value,proposed));return true;
        });
    }
    private ResetTarget resetTarget(NativeIdentityAuthority.Context c,long user){
        c.requirePlatform();if(user==c.actor)throw NativeIdentityAuthority.denied();
        var rows=jdbc.query("SELECT enabled,builtin FROM `user` WHERE id=? AND deleted_at IS NULL FOR UPDATE",(rs,n)->new ResetTarget(user,rs.getBoolean(1),rs.getBoolean(2)),user);
        if(rows.size()!=1)throw NativeIdentityAuthority.denied();return rows.getFirst();
    }
    private void decideReset(NativeIdentityAuthority.Context c,String action,ResetTarget target,NativeIdentityCommands.CredentialView view,String proposed){
        var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(view.userId()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")),new PolicyModel.Flag(false));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")),new PolicyModel.Flag(target.enabled()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetBuiltin")),new PolicyModel.Flag(target.builtin()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialState")),new PolicyModel.Text(view.state()));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text(view.generation()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialRealm")),new PolicyModel.Text("GLOBAL"));
        facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialGeneration")),new PolicyModel.Text(view.generation()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedCredentialGeneration")),new PolicyModel.Text(proposed));c.decide(action,view.userId(),facts);
    }
    private NativeIdentityCommands.CredentialView write(NativeIdentityAuthority.Context c,String action,UUID command,long user,long expected,String password,NativeIdentityCommands.CredentialView before,Material material){
        return write(c,action,command,user,expected,password,before,material,(value,proposed)->decide(c,action,value,proposed));
    }
    private NativeIdentityCommands.CredentialView write(NativeIdentityAuthority.Context c,String action,UUID command,long user,long expected,String password,NativeIdentityCommands.CredentialView before,Material material,BiConsumer<NativeIdentityCommands.CredentialView,String> decision){
        String digest=JdbcNativeIdentityProfiles.digest(action,Long.toString(user),before.realmKey(),Long.toString(expected),c.authorizationProof());
        var receipts=jdbc.queryForList("SELECT subject_id,scope_type,scope_key,operation_kind,target_user_id,payload_sha256,result_credential_id,result_credential_generation FROM pbac_identity_command_receipt WHERE command_id=? FOR UPDATE",command.toString());
        if(!receipts.isEmpty()){
            var r=receipts.getFirst();if(!r.get("subject_id").toString().equals(Long.toString(c.actor))||!r.get("scope_type").equals(c.scopeType)||!r.get("scope_key").equals(key(c))||!r.get("operation_kind").equals(action)||!r.get("target_user_id").toString().equals(Long.toString(user))||!r.get("payload_sha256").equals(digest)||material==null||!r.get("result_credential_id").toString().equals(Long.toString(material.id()))||!r.get("result_credential_generation").toString().equals(Long.toString(material.generation()))||material.encoded()==null||!matches.test(password,material.encoded()))throw JdbcNativeIdentityProfiles.conflict();
            decision.accept(before,before.generation());return before;
        }
        long current=material==null?0:material.generation();if(current!=expected)throw JdbcNativeIdentityProfiles.conflict();long next=Math.addExact(current,1);decision.accept(before,Long.toString(next));
        String encoded=Objects.requireNonNull(encode.apply(password));if(encoded.isBlank()||encoded.equals(password))throw new IllegalStateException("Configured password encoder required");
        String config=new ObjectMapper().writeValueAsString(Map.of("password",encoded));long id;
        if(material==null)throw NativeIdentityAuthority.denied();
        id=material.id();if(jdbc.update("UPDATE user_auth_credential SET authentication_configuration=?,credential_generation=credential_generation+1,updated_at=CURRENT_TIMESTAMP WHERE id=? AND user_id=? AND credential_generation=? AND realm_key='GLOBAL'",config,id,user,expected)!=1)throw JdbcNativeIdentityProfiles.conflict();
        var afterMaterial=exact(user,before.realmKey());var after=view(user,before.realmKey(),afterMaterial);decision.accept(before,after.generation());
        jdbc.update("INSERT INTO pbac_identity_command_receipt(command_id,subject_id,scope_type,scope_key,operation_kind,target_user_id,payload_sha256,result_revision,result_credential_id,result_credential_generation) VALUES(?,?,?,?,?,?,?,?,?,?)",command.toString(),c.actor,c.scopeType,key(c),action,user,digest,next,id,next);
        audit.accept(new Mutation(c.actor,c.scopeType,c.tenant,command,action,before,after,digest));invalidate.accept(new Invalidation(user,before.realmKey(),c.actor));return after;
    }
    private Material selected(NativeIdentityAuthority.Context c,long user){return selected(c,user,true);}
    private Material selected(NativeIdentityAuthority.Context c,long user,boolean write){var account=exact(user,"GLOBAL",write);if(account==null)throw NativeIdentityAuthority.denied();return account;}
    private Material exact(long user,String realm){return exact(user,realm,true);}
    private Material exact(long user,String realm,boolean write){var rows=jdbc.query("SELECT id,credential_generation,realm_key,JSON_UNQUOTE(JSON_EXTRACT(authentication_configuration,'$.password')),expires_at FROM user_auth_credential WHERE user_id=? AND BINARY authentication_provider=BINARY 'LOCAL' AND BINARY authentication_type=BINARY 'PASSWORD' AND BINARY realm_key=BINARY ? "+(write?"FOR UPDATE":"FOR SHARE"),(rs,n)->{var expiry=rs.getObject(5,java.time.LocalDateTime.class);return new Material(rs.getLong(1),rs.getLong(2),rs.getString(3),rs.getString(4),expiry==null?null:expiry.atZone(zone).toInstant(),null);},user,realm);if(rows.size()>1)throw NativeIdentityAuthority.denied();return rows.isEmpty()?null:new Material(rows.getFirst().id(),rows.getFirst().generation(),rows.getFirst().realmKey(),rows.getFirst().encoded(),rows.getFirst().expiry(),true);}
    private NativeIdentityCommands.CredentialView view(long user,String realm,Material row){String state=row==null?"ABSENT":row.expiry()!=null&&!authority.clock.instant().isBefore(row.expiry())?"EXPIRED":Boolean.TRUE.equals(row.enabled())?"ACTIVE":"DISABLED";return new NativeIdentityCommands.CredentialView(Long.toString(user),row==null?null:Long.toString(row.id()),row==null?"0":Long.toString(row.generation()),realm,state,"GLOBAL".equals(realm));}
    private void member(NativeIdentityAuthority.Context c,long user){
        if(c.tenant==null){if(user!=c.actor)throw NativeIdentityAuthority.denied();}
        else if(jdbc.queryForList("SELECT id FROM tenant_user WHERE user_id=? AND tenant_id=? AND status='ACTIVE' AND (joined_at IS NULL OR joined_at<=?) AND (left_at IS NULL OR left_at>?) FOR SHARE",Long.class,user,c.tenant,LocalDateTime.ofInstant(authority.clock.instant(),zone),LocalDateTime.ofInstant(authority.clock.instant(),zone)).size()!=1)throw NativeIdentityAuthority.denied();
        if(jdbc.queryForList("SELECT user_id FROM user_scope_profile WHERE user_id=? AND BINARY scope_key=BINARY ? FOR SHARE",Long.class,user,key(c)).size()!=1)throw NativeIdentityAuthority.denied();
    }
    private void decide(NativeIdentityAuthority.Context c,String action,NativeIdentityCommands.CredentialView view,String proposed){c.decide(action,view.userId(),passwordFacts(c,view,proposed));}
    private Map<PolicyModel.Attribute, PolicyModel.Value> passwordFacts(NativeIdentityAuthority.Context c, NativeIdentityCommands.CredentialView view, String proposed) {var facts=new HashMap<PolicyModel.Attribute,PolicyModel.Value>();facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId")),new PolicyModel.Text(view.userId()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")),new PolicyModel.Flag(view.userId().equals(Long.toString(c.actor))));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"membershipStatus")),new PolicyModel.Text("ACTIVE"));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"revision")),new PolicyModel.Text(view.generation()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialRealm")),new PolicyModel.Text(view.realmKey()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"credentialGeneration")),new PolicyModel.Text(view.generation()));facts.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedCredentialGeneration")),new PolicyModel.Text(proposed));return facts;}
    private static String key(NativeIdentityAuthority.Context c){return c.tenant==null?"PLATFORM":"TENANT:"+c.tenant;}
    private static String self(String tenant,String platform){return "PLATFORM".equals(com.tiny.platform.core.oauth.tenant.TenantContext.getActiveScopeType())?platform:tenant;}
    private static long generation(String value){if("0".equals(value))return 0;return JdbcNativeIdentityProfiles.revision(value);}
    private static void oldSecret(String value){if(value==null||value.isEmpty()||value.length()>1024||value.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Bounded original password required");}
    private static void secret(String value){if(value==null||value.length()<12||value.length()>1024||value.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Bounded non-control password required");}
}
