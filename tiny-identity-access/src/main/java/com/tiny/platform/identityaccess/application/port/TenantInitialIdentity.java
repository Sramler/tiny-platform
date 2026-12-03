package com.tiny.platform.identityaccess.application.port;

/** Native identity initialization for an explicitly authorized new tenant baseline. */
public interface TenantInitialIdentity {
    record Command(long tenantId,long initialRoleId,long issuerId,String username,String nickname,
                   String email,String phone,String encodedCredential){}
    record Result(long userId,long assignmentId){}
    @FunctionalInterface interface Authority {void validate();}
    Result initialize(Command command,Authority authority);
}
