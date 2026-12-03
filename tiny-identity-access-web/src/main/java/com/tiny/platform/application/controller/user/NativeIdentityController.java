package com.tiny.platform.application.controller.user;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.core.oauth.security.CurrentActorResolver;
import com.tiny.platform.core.oauth.security.PermissionVersionService;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.util.*;
import org.springframework.http.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

/** Strict transport for source-fenced native identity commands; no transport permission expressions. */
@RestController
public final class NativeIdentityController {
    private final NativeIdentityCommands commands;
    private final PermissionVersionService versions;
    public NativeIdentityController(NativeIdentityCommands commands,PermissionVersionService versions){this.commands=Objects.requireNonNull(commands);this.versions=Objects.requireNonNull(versions);}
    public record Profile(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String displayName,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String email,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String phone){
        @JsonAnySetter public void unknown(String field,Object value){throw invalid();}
        NativeIdentityCommands.Profile nativeValue(){return new NativeIdentityCommands.Profile(displayName,email,phone);}
    }
    public record Definition(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String username,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String userCode,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityBooleanDeserializer.class) Boolean enabled,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityBooleanDeserializer.class) Boolean accountNonExpired,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityBooleanDeserializer.class) Boolean accountNonLocked,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityBooleanDeserializer.class) Boolean credentialsNonExpired){
        @JsonAnySetter public void unknown(String field,Object value){throw invalid();}
        NativeIdentityCommands.Definition nativeValue(){return new NativeIdentityCommands.Definition(username,userCode,required(enabled),required(accountNonExpired),required(accountNonLocked),required(credentialsNonExpired));}
    }
    public record ProfileWrite(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedRevision,Profile profile){@JsonAnySetter public void unknown(String field,Object value){throw invalid();}}
    public record Provision(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String username,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String userCode,Profile profile,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String initialPassword){
        @JsonAnySetter public void unknown(String field,Object value){throw invalid();}
        @Override public String toString(){return "Provision[secret=REDACTED]";}
    }
    public record PasswordChange(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedCredentialId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedGeneration,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String oldPassword,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String newPassword,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityBooleanDeserializer.class) Boolean confirmAccountChange){
        @JsonAnySetter public void unknown(String field,Object value){throw invalid();}
        @Override public String toString(){return "PasswordChange[secrets=REDACTED]";}
    }
    public record PasswordReset(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedCredentialId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedGeneration,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String newPassword,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityBooleanDeserializer.class) Boolean confirmAccountChange){
        @JsonAnySetter public void unknown(String field,Object value){throw invalid();}
        @Override public String toString(){return "PasswordReset[secret=REDACTED]";}
    }
    public record GlobalCreate(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,Definition definition){@JsonAnySetter public void unknown(String field,Object value){throw invalid();}}
    public record GlobalDelete(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedRevision){@JsonAnySetter public void unknown(String field,Object value){throw invalid();}}
    public record GlobalWrite(@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String commandId,@tools.jackson.databind.annotation.JsonDeserialize(using=NativeIdentityStringDeserializer.class) String expectedRevision,Definition definition){@JsonAnySetter public void unknown(String field,Object value){throw invalid();}}
    @GetMapping("/sys/users/{userId}/profile") public ResponseEntity<Map<String,Object>> profile(@PathVariable("userId") String userId){validateOriginalContext();return profileResponse(commands.readTenantProfile(id(userId)),HttpStatus.OK);}
    @GetMapping("/sys/users/{userId}/profile/edit")
    public ResponseEntity<Map<String,Object>> profileForEdit(@PathVariable("userId") String userId) {
        validateOriginalContext();
        return profileResponse(commands.readTenantProfileForEdit(id(userId)),HttpStatus.OK);
    }
    @PutMapping("/sys/users/{userId}/profile") public ResponseEntity<Map<String,Object>> profile(@PathVariable("userId") String userId,@RequestBody ProfileWrite request){validateOriginalContext();return profileResponse(commands.updateTenantProfile(new NativeIdentityCommands.ProfileUpdate(uuid(request.commandId()),id(userId),revision(request.expectedRevision(),false),profile(request.profile()))),HttpStatus.OK);}
    @PostMapping("/sys/user-provisions") public ResponseEntity<Map<String,Object>> provision(@RequestBody Provision request){validateOriginalContext();return profileResponse(commands.provisionTenantIdentity(new NativeIdentityCommands.Provision(uuid(request.commandId()),request.username(),request.userCode(),profile(request.profile()),request.initialPassword())),HttpStatus.CREATED);}
    @GetMapping("/self/identity/profile") public ResponseEntity<Map<String,Object>> selfProfile(){validateOriginalContext();return profileResponse(commands.readOwnProfile(),HttpStatus.OK);}
    @PutMapping("/self/identity/profile") public ResponseEntity<Map<String,Object>> selfProfile(@RequestBody ProfileWrite request){validateOriginalContext();return profileResponse(commands.updateOwnProfile(uuid(request.commandId()),revision(request.expectedRevision(),false),profile(request.profile())),HttpStatus.OK);}
    @GetMapping("/self/identity/credential")
    public ResponseEntity<Map<String,Object>> selfCredential() {
        validateOriginalContext();
        var self = commands.readOwnPassword();
        var body = credentialBody(self.credential());
        body.put("canChangePassword", self.canChangePassword());
        body.put("newPasswordRules", NativeIdentityCommands.NewPasswordRules.ACCOUNT_PASSWORD);
        return response(body, HttpStatus.OK);
    }
    @PostMapping("/self/identity/password") public ResponseEntity<Map<String,Object>> selfPassword(@RequestBody PasswordChange request){validateOriginalContext();
        var original=VerifiedCredentialContext.current();if(original==null||original.kind()!=VerifiedCredentialContext.Kind.REQUEST)throw invalid();
        var password=original.originalFactors().stream().filter(f->"FACTOR_PASSWORD".equals(f.factorAuthority())).toList();if(password.size()!=1)throw invalid();
        commands.changeOwnPassword(new NativeIdentityCommands.PasswordChange(uuid(request.commandId()),revision(request.expectedCredentialId(),false),revision(request.expectedGeneration(),false),request.oldPassword(),request.newPassword(),required(request.confirmAccountChange())));
        var body=context();body.put("requiresRelogin",true);body.put("affectedRealm",password.getFirst().realm().key());return response(body,HttpStatus.OK);
    }
    @PostMapping("/platform/user-provisions") public ResponseEntity<Map<String,Object>> provisionPlatform(@RequestBody Provision request){validateOriginalContext();return profileResponse(commands.provisionPlatformIdentity(new NativeIdentityCommands.Provision(uuid(request.commandId()),request.username(),request.userCode(),profile(request.profile()),request.initialPassword())),HttpStatus.CREATED);}
    @GetMapping("/platform/identities/{userId}/password-reset") public ResponseEntity<Map<String,Object>> passwordReset(@PathVariable("userId") String userId){platformResetTarget(userId);return response(credentialBody(commands.readPasswordReset(id(userId))), HttpStatus.OK);}
    @PostMapping("/platform/identities/{userId}/password-reset") public ResponseEntity<Map<String,Object>> passwordReset(@PathVariable("userId") String userId,@RequestBody PasswordReset request){
        long target=platformResetTarget(userId);
        commands.resetPassword(new NativeIdentityCommands.PasswordReset(uuid(request.commandId()),target,revision(request.expectedCredentialId(),false),revision(request.expectedGeneration(),false),request.newPassword(),required(request.confirmAccountChange())));
        var body=context();body.put("targetUserId",Long.toString(target));body.put("affectedRealm","GLOBAL");body.put("targetRequiresRelogin",true);return response(body,HttpStatus.OK);
    }
    private static long platformResetTarget(String value){long actor=validateOriginalContext(),target=id(value);if(!"PLATFORM".equals(TenantContext.getActiveScopeType())||TenantContext.getActiveTenantId()!=null||TenantContext.getActiveScopeId()!=null||actor==target)throw new org.springframework.security.access.AccessDeniedException("Platform administrator must target a different account");return target;}
    @PostMapping("/platform/identities/{userId}/deletion") public ResponseEntity<Map<String,Object>> deleteGlobal(@PathVariable("userId") String userId,@RequestBody GlobalDelete request){long target=platformResetTarget(userId);return globalResponse(commands.deleteGlobalIdentity(new NativeIdentityCommands.GlobalDelete(uuid(request.commandId()),target,revision(request.expectedRevision(),false))),HttpStatus.OK);}
    @GetMapping("/platform/identities/{userId}/edit") public ResponseEntity<Map<String,Object>> globalForEdit(@PathVariable("userId") String userId){validateOriginalContext();return globalResponse(commands.readGlobalIdentityForEdit(id(userId)),HttpStatus.OK);}
    @GetMapping("/platform/identities/{userId}") public ResponseEntity<Map<String,Object>> global(@PathVariable("userId") String userId){validateOriginalContext();return globalResponse(commands.readGlobalIdentity(id(userId)),HttpStatus.OK);}
    @PostMapping("/platform/identities") public ResponseEntity<Map<String,Object>> global(@RequestBody GlobalCreate request){validateOriginalContext();return globalResponse(commands.createGlobalIdentity(uuid(request.commandId()),definition(request.definition())),HttpStatus.CREATED);}
    @PutMapping("/platform/identities/{userId}") public ResponseEntity<Map<String,Object>> global(@PathVariable("userId") String userId,@RequestBody GlobalWrite request){validateOriginalContext();return globalResponse(commands.updateGlobalIdentity(new NativeIdentityCommands.GlobalUpdate(uuid(request.commandId()),id(userId),revision(request.expectedRevision(),false),definition(request.definition()))),HttpStatus.OK);}
    private ResponseEntity<Map<String,Object>> profileResponse(NativeIdentityCommands.View view,HttpStatus status){var body=context();body.put("userId",view.userId());body.put("revision",view.revision());body.put("profile",view.profile());return response(body,status);}
    private Map<String,Object> credentialBody(NativeIdentityCommands.CredentialView view){var body=context();body.put("userId",view.userId());body.put("credentialId",view.credentialId());body.put("generation",view.generation());body.put("realmKey",view.realmKey());body.put("state",view.state());body.put("sharedAcrossScopes",view.sharedAcrossScopes());return body;}
    private ResponseEntity<Map<String,Object>> globalResponse(NativeIdentityCommands.GlobalView view,HttpStatus status){var body=context();body.put("userId",view.userId());body.put("revision",view.revision());body.put("definition",view.definition());body.put("builtin",view.builtin());body.put("deleted",view.deleted());body.put("editPresentation",view.editPresentation());return response(body,status);}
    static Long validateOriginalContext(){
        var authentication=SecurityContextHolder.getContext().getAuthentication();Long subject=CurrentActorResolver.resolveUserId(authentication);var trusted=VerifiedCredentialContext.current();
        String scope=TenantContext.getActiveScopeType();Long tenant=TenantContext.getActiveTenantId(),scopeId=TenantContext.getActiveScopeId();
        if(authentication==null||!authentication.isAuthenticated()||authentication instanceof org.springframework.security.authentication.AnonymousAuthenticationToken||subject==null||trusted==null||trusted.kind()!=VerifiedCredentialContext.Kind.REQUEST||trusted.subjectId()!=subject||!Objects.equals(trusted.tenantId(),tenant)||!Objects.equals(trusted.scopeType(),scope)||!Objects.equals(trusted.scopeId(),scopeId))throw new VerifiedCredentialContext.Rejected("Original native authentication context required");
        return subject;
    }
    private Map<String,Object> context(){
        Long subject=validateOriginalContext();String scope=TenantContext.getActiveScopeType();Long tenant=TenantContext.getActiveTenantId(),scopeId=TenantContext.getActiveScopeId();
        String version=versions.resolvePermissionsVersion(subject,tenant,scope,scopeId);if(version==null||version.isBlank())throw invalid();
        var body=new LinkedHashMap<String,Object>();body.put("subjectId",subject.toString());body.put("scopeType",scope);body.put("tenantId",tenant==null?null:tenant.toString());body.put("permissionsVersion",version);return body;
    }
    private static ResponseEntity<Map<String,Object>> response(Map<String,Object> body,HttpStatus status){return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);}
    private static NativeIdentityCommands.Profile profile(Profile value){if(value==null)throw invalid();return value.nativeValue();}
    private static NativeIdentityCommands.Definition definition(Definition value){if(value==null)throw invalid();return value.nativeValue();}
    private static boolean required(Boolean value){if(value==null)throw invalid();return value;}
    private static long id(String value){String checked=revision(value,false);try{return Long.parseLong(checked);}catch(NumberFormatException failure){throw invalid();}}
    private static String revision(String value,boolean zero){if(value==null||!value.matches(zero?"0|[1-9][0-9]{0,18}":"[1-9][0-9]{0,18}"))throw invalid();try{Long.parseLong(value);}catch(NumberFormatException failure){throw invalid();}return value;}
    private static UUID uuid(String value){if(value==null||!value.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))throw invalid();return UUID.fromString(value);}
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("Strict native identity command required");}
}
