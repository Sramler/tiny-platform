package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.infrastructure.export.core.NativeExportArtifactStore;
import java.time.Instant;
import java.util.UUID;

/** Server-only bridge; the coordinator owns transaction, persistent lease, original evidence and current row revision checks. */
interface NativeExportArtifactFence {
    enum Phase { UPLOAD, PUBLISH, DOWNLOAD }
    record Bound(Instant expiresAt,String artifactSha256,long artifactSize,String manifestSha256,UUID artifactId,Instant checkedAt,Instant outputUntil){}
    @FunctionalInterface interface Work<T>{T execute(Bound bound)throws Exception;}
    <T>T write(NativeExportArtifactStore.Write reference,Phase phase,long additionalBytes,Work<T> work)throws Exception;
    <T>T read(NativeExportArtifactStore.Read reference,Work<T> work)throws Exception;
}
