package com.tiny.platform.infrastructure.export.core;

import java.io.InputStream;
import java.util.Objects;
import java.util.UUID;

/**
 * Private cluster artifact port. Implementations fence every chunk with the original job/download evidence.
 * No public URL, caller path, node-local published-file fallback or credential/proof content is exposed.
 */
public interface NativeExportArtifactStore {
    record Write(UUID jobId,UUID leaseOwner,long leaseToken,String scopeType,Long scopeId) {
        public Write {Objects.requireNonNull(jobId);Objects.requireNonNull(leaseOwner);if(!("PLATFORM".equals(scopeType)&&scopeId==null||"TENANT".equals(scopeType)&&scopeId!=null&&scopeId>0))throw new IllegalArgumentException("Exact persistent artifact scope required");if(leaseToken<1)throw new IllegalArgumentException("Persistent artifact lease required");}
    }
    record Read(UUID jobId,UUID downloadId) {
        public Read {Objects.requireNonNull(jobId);Objects.requireNonNull(downloadId);}
    }
    record Receipt(UUID artifactId,UUID jobId,String sha256,long size,int chunks) {
        public Receipt {Objects.requireNonNull(artifactId);Objects.requireNonNull(jobId);if(sha256==null || !sha256.matches("[a-f0-9]{64}") || size<1 || chunks<1 || chunks>1024)throw new IllegalArgumentException("Complete bounded artifact receipt required");}
    }
    /** Server-computed expected digest and size come from closed private staging output. */
    Receipt stage(Write write,InputStream source,String expectedSha256,long expectedSize)throws Exception;
    /** Publishes only under the same final native job/manifest transaction and current authority fence. */
    Receipt seal(Write write,Receipt staged,String manifestSha256)throws Exception;
    /** The fresh download certificate binds artifact and manifest; each chunk checks current source and revisions. */
    void transfer(Read read,Receipt published,NativeExportOutput destination)throws Exception;
}
