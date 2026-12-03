package com.tiny.platform.identityaccess.application.port;

import java.util.UUID;

/** Distinct native identity boundaries; tenant commands cannot mutate shared identity definitions. */
public interface NativeIdentityCommands {
    final class Conflict extends IllegalStateException { public Conflict(){super("Native identity revision or command UUID conflict");} }
    record Profile(String displayName,String email,String phone) {
        public Profile { bounded(displayName,100);bounded(email,254);bounded(phone,50); }
        private static void bounded(String value,int max){if(value!=null&&(value.length()>max||value.chars().anyMatch(Character::isISOControl)))throw new IllegalArgumentException("Invalid profile value");}
    }
    record Definition(String username,String userCode,boolean enabled,boolean accountNonExpired,
            boolean accountNonLocked,boolean credentialsNonExpired) {
        public Definition {if(username==null||!username.matches("[A-Za-z0-9_.@-]{1,50}")||userCode==null||!userCode.matches("[A-Za-z0-9_.-]{1,64}"))throw new IllegalArgumentException("Stable global identity definition required");}
    }
    record View(String userId,String revision,Profile profile) {}
    record CredentialView(String userId,String credentialId,String generation,String realmKey,String state,boolean sharedAcrossScopes) {
        public CredentialView {
            positive(userId);if(!java.util.Set.of("ABSENT","ACTIVE","DISABLED","EXPIRED").contains(state))throw new IllegalArgumentException("Explicit credential state required");
            if("ABSENT".equals(state)){if(credentialId!=null||!"0".equals(generation))throw new IllegalArgumentException("Absent material must carry null ID and generation zero");}
            else {positive(credentialId);positive(generation);}
            if(realmKey==null)throw new IllegalArgumentException("Explicit credential realm required");
            if(!realmKey.equals("GLOBAL"))throw new IllegalArgumentException("Account credential realm required");
            if(sharedAcrossScopes!=realmKey.equals("GLOBAL"))throw new IllegalArgumentException("Shared credential flag must match actual realm");
        }
        private static void positive(String value){if(value==null||!value.matches("[1-9][0-9]{0,18}")||Long.parseLong(value)<=0)throw new IllegalArgumentException("Canonical positive identity required");}
    }
    /** Presentation hint only; mutations must independently authorize current/proposed facts. */
    record EditPresentation(String state,java.util.Set<String> editableFields) {
        public EditPresentation {
            editableFields=java.util.Set.copyOf(editableFields);
            if(!java.util.Set.of("UNAVAILABLE","CONDITIONAL","AVAILABLE").contains(state)
                || !java.util.Set.of("username","enabled","accountNonExpired","accountNonLocked","credentialsNonExpired").containsAll(editableFields)
                || "UNAVAILABLE".equals(state)&&!editableFields.isEmpty())throw new IllegalArgumentException("Invalid identity edit presentation");
        }
        public static EditPresentation unavailable(){return new EditPresentation("UNAVAILABLE",java.util.Set.of());}
    }
    record GlobalView(String userId,String revision,Definition definition,boolean builtin,boolean deleted,EditPresentation editPresentation) {
        public GlobalView {if(editPresentation==null)editPresentation=EditPresentation.unavailable();}
        public GlobalView(String userId,String revision,Definition definition,boolean builtin,boolean deleted){this(userId,revision,definition,builtin,deleted,EditPresentation.unavailable());}
        public GlobalView(String userId,String revision,Definition definition,boolean builtin){this(userId,revision,definition,builtin,false);}
    }
    record GlobalDelete(UUID commandId,long userId,String expectedRevision) {}
    record Provision(UUID commandId,String username,String userCode,Profile profile,String initialPassword) { @Override public String toString(){return "Provision[commandId="+commandId+", secret=REDACTED]";} }
    record ProfileUpdate(UUID commandId,long userId,String expectedRevision,Profile profile) {}
    record PasswordChange(UUID commandId,String expectedCredentialId,String expectedCredentialGeneration,String oldPassword,String newPassword,boolean confirmAccountChange) { @Override public String toString(){return "PasswordChange[commandId="+commandId+", secrets=REDACTED]";} }
    record PasswordReset(UUID commandId,long userId,String expectedCredentialId,String expectedCredentialGeneration,String newPassword,boolean confirmAccountChange) { @Override public String toString(){return "PasswordReset[commandId="+commandId+", secret=REDACTED]";} }
    record GlobalUpdate(UUID commandId,long userId,String expectedRevision,Definition definition) {}
    View readTenantProfile(long userId);
    View readTenantProfileForEdit(long userId);
    View provisionTenantIdentity(Provision command);
    View provisionPlatformIdentity(Provision command);
    View updateTenantProfile(ProfileUpdate command);
    View readOwnProfile();
    View updateOwnProfile(UUID commandId,String expectedRevision,Profile profile);
    record SelfPasswordView(CredentialView credential, boolean canChangePassword) {}
    record NewPasswordRules(int minLength, int maxUtf8Bytes) {
        public static final NewPasswordRules ACCOUNT_PASSWORD = new NewPasswordRules(12, 72);
        public void validate(String password) {
            if (password == null || password.length() < minLength || password.length() > maxUtf8Bytes
                    || password.chars().anyMatch(Character::isISOControl)
                    || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > maxUtf8Bytes) {
                throw new IllegalArgumentException("New password does not meet account password requirements");
            }
        }
    }
    SelfPasswordView readOwnPassword();
    void changeOwnPassword(PasswordChange command);
    CredentialView readPasswordReset(long userId);
    void resetPassword(PasswordReset command);
    GlobalView deleteGlobalIdentity(GlobalDelete command);
    GlobalView readGlobalIdentity(long userId);
    GlobalView readGlobalIdentityForEdit(long userId);
    GlobalView createGlobalIdentity(UUID commandId,Definition definition);
    GlobalView updateGlobalIdentity(GlobalUpdate command);
}
