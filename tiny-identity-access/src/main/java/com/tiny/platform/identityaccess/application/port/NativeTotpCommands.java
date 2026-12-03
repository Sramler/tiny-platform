package com.tiny.platform.identityaccess.application.port;

import java.time.Instant;
import java.util.UUID;

/** Owner-only enrollment and current material lifecycle. Pending secrets never become an authentication source. */
public interface NativeTotpCommands {
    final class EnrollmentCodeRejected extends RuntimeException {
        public EnrollmentCodeRejected(){super("验证码未通过或尝试次数受限，请核对当前绑定二维码对应的验证码后重试");}
    }
    record Enrollment(String enrollmentId,String revision,String state,Instant expiresAt,String baseCredentialId,String baseCredentialGeneration){}
    record View(NativeIdentityCommands.CredentialView credential,Enrollment enrollment){}
    record Setup(UUID commandId,String expectedCredentialGeneration,String expectedEnrollmentId,String expectedEnrollmentRevision){}
    /** Only this no-store owner command response may contain the setup URI. Audit/receipt never store the URI. */
    record SetupResult(View view,String otpauthUri){@Override public String toString(){return "SetupResult[view="+view+", privateSetupUri=REDACTED]";}}
    record Activate(UUID commandId,String enrollmentId,String expectedEnrollmentRevision,String expectedCredentialGeneration,String totpCode){@Override public String toString(){return "Activate[commandId="+commandId+", code=REDACTED]";}}
    record Revoke(UUID commandId,String expectedCredentialId,String expectedCredentialGeneration,boolean confirmAccountRevocation){}
    View read();
    SetupResult setup(Setup command);
    void activate(Activate command);
    void revoke(Revoke command);
}
