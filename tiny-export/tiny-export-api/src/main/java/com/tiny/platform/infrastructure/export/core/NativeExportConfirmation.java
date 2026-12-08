package com.tiny.platform.infrastructure.export.core;
import java.time.Instant;import java.util.*;
/** The browser asserts its intended identity; only the server preparation carries immutable current sources. */
public interface NativeExportConfirmation {
 record Expected(String expectedActorId,String expectedScopeType,String expectedScopeId){public Expected{positive(expectedActorId);if("PLATFORM".equals(expectedScopeType)){if(expectedScopeId!=null)throw new IllegalArgumentException("Platform has no tenant ID");}else if("TENANT".equals(expectedScopeType))positive(expectedScopeId);else throw new IllegalArgumentException("Exact browser scope assertion required");}}
 record Intent(UUID commandId,NativeExportCommands.Mode mode,NativeExportRequest request,Expected expected){public Intent{Objects.requireNonNull(commandId);Objects.requireNonNull(mode);Objects.requireNonNull(request);Objects.requireNonNull(expected);}}
 record Prepared(UUID previewId,UUID commandId,NativeExportCommands.Mode mode,String inputHash,String sourceHash,String releaseEpoch,Instant expiresAt){public Prepared{Objects.requireNonNull(previewId);Objects.requireNonNull(commandId);Objects.requireNonNull(mode);sha(inputHash);sha(sourceHash);positive(releaseEpoch);Objects.requireNonNull(expiresAt);}}
 record Commit(UUID previewId,UUID commandId){public Commit{Objects.requireNonNull(previewId);Objects.requireNonNull(commandId);}}
 Prepared prepare(Intent intent);
 Prepared prepareAuto(Intent intent);
 NativeExportCommands.Submitted commit(NativeExportCommands.Mode mode,Commit command);
 private static void positive(String value){if(value==null||!value.matches("[1-9][0-9]*"))throw new IllegalArgumentException("Canonical positive string identifier required");Long.parseLong(value);}
 private static void sha(String value){if(value==null||!value.matches("[a-f0-9]{64}"))throw new IllegalArgumentException("Canonical immutable server digest required");}
}
