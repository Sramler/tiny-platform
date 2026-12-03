package com.tiny.platform.identityaccess.application.port;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Scope-owned image commands; the subject and scope are server-authoritative, never request fields. */
public interface NativeAvatarCommands {
    boolean hasOwnAvatar();
    View readOwn();
    View readScoped(long userId);
    Prepared prepareUpload(PrepareUpload command);
    Prepared prepareDelete(PrepareDelete command);
    View uploadOwn(Upload command);
    View deleteOwn(Delete command);
    Instant checkpointOutput(UUID outputLeaseId);
    void closeOutput(UUID outputLeaseId);
    record Expected(String expectedActorId,String expectedScopeType,String expectedScopeId){public Expected{if(expectedActorId==null||!expectedActorId.matches("[1-9][0-9]*")||!("PLATFORM".equals(expectedScopeType)?expectedScopeId==null:"TENANT".equals(expectedScopeType)&&expectedScopeId!=null&&expectedScopeId.matches("[1-9][0-9]*")))throw new IllegalArgumentException("Exact expected browser identity/scope required");Long.parseLong(expectedActorId);if(expectedScopeId!=null)Long.parseLong(expectedScopeId);}}
    record Prepared(UUID previewId,UUID commandId,String sourceHash,String releaseEpoch,Instant expiresAt){public Prepared{Objects.requireNonNull(previewId);Objects.requireNonNull(commandId);Objects.requireNonNull(sourceHash);Objects.requireNonNull(releaseEpoch);Objects.requireNonNull(expiresAt);}}
    record PrepareUpload(UUID commandId,String expectedRevision,Expected expected,String declaredContentType,byte[] content){public PrepareUpload{Objects.requireNonNull(commandId);Objects.requireNonNull(expectedRevision);Objects.requireNonNull(expected);Objects.requireNonNull(declaredContentType);content=bounded(content);}@Override public byte[] content(){return content.clone();}}
    record PrepareDelete(UUID commandId,String expectedRevision,Expected expected){public PrepareDelete{Objects.requireNonNull(commandId);Objects.requireNonNull(expectedRevision);Objects.requireNonNull(expected);}}
    record Upload(UUID commandId,UUID previewId,String declaredContentType,byte[] content) {public Upload{Objects.requireNonNull(commandId);Objects.requireNonNull(previewId);Objects.requireNonNull(declaredContentType);content=bounded(content);}@Override public byte[] content(){return content.clone();}}
    record Delete(UUID commandId,UUID previewId) {public Delete{Objects.requireNonNull(commandId);Objects.requireNonNull(previewId);}}
    private static byte[] bounded(byte[] content){byte[] copy=Objects.requireNonNull(content).clone();if(copy.length<1||copy.length>1024*1024)throw new IllegalArgumentException("Bounded avatar input required");return copy;}
    record View(String subjectId,String scopeType,String scopeId,String userId,String profileRevision,String revision,
                String membershipStatus,boolean present,String contentType,long size,String contentSha256,byte[] content,Instant authorityUntil,UUID outputLeaseId) {
        public View{content=content==null?null:content.clone();Objects.requireNonNull(authorityUntil);if(present&&(content==null||size!=content.length||size<1||size>1024*1024||contentSha256==null))throw new IllegalArgumentException("Complete bounded avatar view required");if(!present&&(content!=null||size!=0||contentSha256!=null))throw new IllegalArgumentException("Absent avatar cannot carry image material");}
        @Override public byte[] content(){return content==null?null:content.clone();}
    }
    final class Conflict extends RuntimeException {public Conflict(){super("Avatar command or revision changed");}}
}
