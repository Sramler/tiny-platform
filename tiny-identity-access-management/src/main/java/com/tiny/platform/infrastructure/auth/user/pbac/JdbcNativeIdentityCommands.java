package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import java.time.*;
import java.util.*;
import java.util.function.*;
import javax.sql.DataSource;
import org.springframework.transaction.PlatformTransactionManager;

/** Mandatory production composition: all callbacks run inside the original owned business transaction. */
public final class JdbcNativeIdentityCommands implements NativeIdentityCommands {
    public record ProfileMutation(long actor,String scopeType,Long tenant,UUID commandId,View before,View after,String payloadSha256){}
    public record CredentialMutation(long actor,String scopeType,Long tenant,UUID commandId,String action,CredentialView before,CredentialView after,String payloadSha256){}
    public record GlobalMutation(long actor,UUID commandId,GlobalView before,GlobalView after,String payloadSha256){}
    public record ProvisionMutation(long actor,Long tenant,UUID commandId,View result,String payloadSha256){}
    public record CredentialInvalidation(long target,String realmKey,long actor){}
    private final JdbcNativeIdentityProfiles profiles;private final JdbcNativeIdentityPasswords passwords;
    private final JdbcNativeGlobalIdentities globals;private final JdbcNativeTenantIdentityProvisioning provision;
    private final JdbcNativePlatformIdentityProvisioning platformProvision;
    public JdbcNativeIdentityCommands(DataSource source,PlatformTransactionManager manager,JdbcPolicyReleaseStore policies,OperationRegistry registry,Clock clock,ZoneId zone,Duration recentTotpAge,
            Function<String,String> passwordEncoder,BiPredicate<String,String> passwordMatcher,
            Consumer<List<PbacExecutionService.AuditRecord>> decisionAudit,
            Consumer<ProfileMutation> profileAudit,Consumer<CredentialMutation> credentialAudit,
            Consumer<GlobalMutation> globalAudit,Consumer<ProvisionMutation> provisionAudit,
            Consumer<CredentialInvalidation> invalidateCredential,BiConsumer<Long,Long> invalidateGlobal){
        Objects.requireNonNull(profileAudit);Objects.requireNonNull(credentialAudit);Objects.requireNonNull(globalAudit);Objects.requireNonNull(provisionAudit);Objects.requireNonNull(invalidateCredential);
        var authority=new NativeIdentityAuthority(source,manager,policies,registry,clock,zone,recentTotpAge,decisionAudit);
        profiles=new JdbcNativeIdentityProfiles(source,authority,m->profileAudit.accept(new ProfileMutation(m.actor(),m.scopeType(),m.tenant(),m.commandId(),m.before(),m.after(),m.payloadSha256())));
        passwords=new JdbcNativeIdentityPasswords(source,authority,zone,passwordEncoder,passwordMatcher,m->credentialAudit.accept(new CredentialMutation(m.actor(),m.scopeType(),m.tenant(),m.commandId(),m.action(),m.before(),m.after(),m.payloadSha256())),m->invalidateCredential.accept(new CredentialInvalidation(m.target(),m.realmKey(),m.actor())));
        globals=new JdbcNativeGlobalIdentities(source,authority,m->globalAudit.accept(new GlobalMutation(m.actor(),m.commandId(),m.before(),m.after(),m.payloadSha256())),invalidateGlobal);
        provision=new JdbcNativeTenantIdentityProvisioning(source,authority,passwordEncoder,passwordMatcher,m->provisionAudit.accept(new ProvisionMutation(m.actor(),m.tenant(),m.commandId(),m.result(),m.payloadSha256())));
        platformProvision=new JdbcNativePlatformIdentityProvisioning(source,authority,passwordEncoder,passwordMatcher,m->provisionAudit.accept(new ProvisionMutation(m.actor(),null,m.commandId(),m.result(),m.payloadSha256())));
    }
    @Override public View readTenantProfile(long userId){return profiles.readTenant(userId);}
    @Override public View readTenantProfileForEdit(long userId){return profiles.readTenantForEdit(userId);}
    @Override public View provisionTenantIdentity(Provision command){return provision.provision(command);}
    @Override public View provisionPlatformIdentity(Provision command){return platformProvision.provision(command);}
    @Override public View updateTenantProfile(ProfileUpdate command){return profiles.updateTenant(command);}
    @Override public View readOwnProfile(){return profiles.readOwn();}
    @Override public View updateOwnProfile(UUID commandId,String expectedRevision,Profile profile){return profiles.updateOwn(commandId,expectedRevision,profile);}
    @Override public SelfPasswordView readOwnPassword(){return passwords.readOwn();}
    @Override public void changeOwnPassword(PasswordChange command){passwords.changeOwn(command);}
    @Override public CredentialView readPasswordReset(long userId){return passwords.readReset(userId);}
    @Override public void resetPassword(PasswordReset command){passwords.reset(command);}
    @Override public GlobalView deleteGlobalIdentity(GlobalDelete command){return globals.delete(command);}
    @Override public GlobalView readGlobalIdentity(long userId){return globals.read(userId);}
    @Override public GlobalView readGlobalIdentityForEdit(long userId){return globals.readForEdit(userId);}
    @Override public GlobalView createGlobalIdentity(UUID commandId,Definition definition){return globals.create(commandId,definition);}
    @Override public GlobalView updateGlobalIdentity(GlobalUpdate command){return globals.update(command);}
}
