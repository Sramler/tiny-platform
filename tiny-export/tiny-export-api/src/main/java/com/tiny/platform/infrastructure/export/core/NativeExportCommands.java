package com.tiny.platform.infrastructure.export.core;

import java.time.Instant;
import java.util.UUID;

/** Native immutable submission and persistent response certificates; no background thread authentication. */
public interface NativeExportCommands {
    enum Mode { SYNC, ASYNC }
    record Submit(UUID commandId,NativeExportRequest request,Mode mode) {
        public Submit {java.util.Objects.requireNonNull(commandId);java.util.Objects.requireNonNull(request);java.util.Objects.requireNonNull(mode);}
    }
    record Submitted(UUID jobId,String scopeType,Long scopeId,long subjectId,String status,Instant authorityUntil){}
    record Download(UUID jobId,UUID certificateId,String fileName,long bytes,Instant authorityUntil){}
    /** Work is persisted and lease-bound. May only use captured original actor and registered workload proof. */
    void execute(UUID jobId);
    /** Fresh currently authenticated caller, independent DOWNLOAD/field/row-source proof. */
    Download prepareDownload(UUID jobId);
    /** For sync only: derives from the submission's explicit DOWNLOAD intent, never refreshed identity. */
    Download prepareSubmittedDownload(UUID jobId);
    /** Fully verifies shared artifact and current manifest before first byte; repeats fences per chunk. */
    void transfer(Download certificate,NativeExportOutput destination)throws Exception;
    /** Records a terminal server-side response. A failed immediate response may precede certificate creation. */
    void finishDelivery(UUID jobId, UUID certificateId, boolean synchronous, boolean delivered);
}
